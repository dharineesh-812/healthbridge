package com.healthbridge.insurance;

import static com.healthbridge.insurance.InsuranceModels.*;
import com.fasterxml.jackson.databind.*;
import com.sun.net.httpserver.*;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.net.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.*;

@Component
class SimulatedTransport {
  record Failure(String code, boolean retryable) {}
  static class Unavailable extends RuntimeException {
    final Failure failure;
    Unavailable(String code, boolean retryable) { failure = new Failure(code, retryable); }
  }

  private final HttpServer gateway;
  private final ExecutorService simulator = Executors.newFixedThreadPool(8);
  private final RestClient client;
  private final ObjectMapper json;
  private final int attempts;
  private final Duration backoff;
  private final Duration responseTimeout;

  SimulatedTransport(ObjectMapper json,
      @Value("${healthbridge.insurance.connect-timeout:PT0.3S}") Duration connectTimeout,
      @Value("${healthbridge.insurance.response-timeout:PT0.5S}") Duration responseTimeout,
      @Value("${healthbridge.insurance.attempts:2}") int attempts,
      @Value("${healthbridge.insurance.retry-backoff:PT0.1S}") Duration backoff) throws IOException {
    if (attempts < 1 || attempts > 4 || connectTimeout.toMillis() < 1 || responseTimeout.toMillis() < 1
        || backoff.isNegative()) throw new IllegalArgumentException("Invalid simulated insurance HTTP settings");
    this.json = json;
    this.attempts = attempts;
    this.backoff = backoff;
    this.responseTimeout = responseTimeout;
    gateway = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 32);
    gateway.setExecutor(simulator);
    gateway.createContext("/", this::respond);
    gateway.start();
    var factory = new SimpleClientHttpRequestFactory();
    factory.setConnectTimeout(connectTimeout);
    factory.setReadTimeout(responseTimeout);
    client = RestClient.builder().requestFactory(factory)
        .baseUrl("http://127.0.0.1:" + gateway.getAddress().getPort()).build();
  }

  JsonNode read(String path, Object payload) {
    for (int attempt = 1; ; attempt++) {
      try {
        var body = client.post().uri(path).contentType(org.springframework.http.MediaType.APPLICATION_JSON)
            .body(payload).retrieve().body(String.class);
        if (body == null) throw new Unavailable("MALFORMED_RESPONSE", false);
        try {
          return json.readTree(body);
        } catch (IOException e) {
          throw new Unavailable("MALFORMED_RESPONSE", false);
        }
      } catch (RestClientException e) {
        var failure = switch (e) {
          case RestClientException io when io.contains(SocketTimeoutException.class) -> new Unavailable("PROVIDER_TIMEOUT", true);
          case ResourceAccessException io -> new Unavailable("PROVIDER_UNAVAILABLE", true);
          case RestClientResponseException http when http.getStatusCode().value() == 429 -> new Unavailable("PROVIDER_RATE_LIMITED", true);
          case RestClientResponseException http when http.getStatusCode().is5xxServerError() -> new Unavailable("PROVIDER_UNAVAILABLE", true);
          default -> new Unavailable("PROVIDER_REJECTED_REQUEST", false);
        };
        if (attempt >= attempts || !failure.failure.retryable()) throw failure;
        try {
          Thread.sleep(backoff.multipliedBy(attempt));
        } catch (InterruptedException interrupted) {
          Thread.currentThread().interrupt();
          throw new Unavailable("VERIFICATION_DEADLINE", false);
        }
      }
    }
  }

  private void respond(HttpExchange exchange) throws IOException {
    try (exchange) {
      if (!exchange.getRequestMethod().equals("POST")) { exchange.sendResponseHeaders(405, -1); return; }
      var input = json.readTree(exchange.getRequestBody().readNBytes(8192));
      var contract = switch (exchange.getRequestURI().getPath()) {
        case "/careshield" -> new Contract(input.path("demo").asText(), input.path("network"), input.path("benefit"));
        case "/medisecure" -> new Contract(input.path("testCase").asText(), input.path("facility"), input.path("terms"));
        case "/healthguard" -> new Contract(input.path("member").path("fixture").asText(),
            input.path("service").path("network"), input.path("service").path("limits"));
        default -> null;
      };
      if (contract == null) { exchange.sendResponseHeaders(404, -1); return; }
      var scenario = Scenario.valueOf(contract.fixture());
      switch (scenario) {
        case TIMEOUT -> {
          try { Thread.sleep(responseTimeout.multipliedBy(2)); }
          catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
        }
        case UNAVAILABLE -> { exchange.sendResponseHeaders(503, -1); return; }
        case RATE_LIMITED -> { exchange.sendResponseHeaders(429, -1); return; }
        default -> { }
      }
      var policy = switch (scenario) {
        case INVALID -> PolicyVerification.INVALID;
        case EXPIRED -> PolicyVerification.EXPIRED;
        default -> PolicyVerification.VALID;
      };
      String reference = "SIM-" + UUID.randomUUID();
      var response = switch (exchange.getRequestURI().getPath()) {
        case "/careshield" -> json.createObjectNode().put("eligible", policy == PolicyVerification.VALID)
            .put("expired", policy == PolicyVerification.EXPIRED).put("confirmation", reference)
            .set("data", json.createObjectNode().set("coverage", contract.rule())
                .deepCopy());
        case "/medisecure" -> json.createObjectNode()
            .put("code", switch (policy) { case VALID -> "00"; case EXPIRED -> "41"; default -> "14"; })
            .put("traceId", reference).set("terms", contract.rule());
        default -> json.createObjectNode().set("eligibility", json.createObjectNode()
            .put("memberStatus", policy.name()).put("reference", reference).set("serviceLimits", contract.rule()));
      };
      switch (exchange.getRequestURI().getPath()) {
        case "/careshield" -> ((com.fasterxml.jackson.databind.node.ObjectNode) response.path("data")).set("network", contract.network());
        case "/medisecure" -> ((com.fasterxml.jackson.databind.node.ObjectNode) response).set("facility", contract.network());
        default -> ((com.fasterxml.jackson.databind.node.ObjectNode) response.path("eligibility")).set("network", contract.network());
      }
      byte[] bytes = scenario == Scenario.MALFORMED ? "{bad".getBytes(java.nio.charset.StandardCharsets.UTF_8)
          : json.writeValueAsBytes(response);
      exchange.getResponseHeaders().set("Content-Type", "application/json");
      exchange.sendResponseHeaders(200, bytes.length);
      exchange.getResponseBody().write(bytes);
    }
  }

  private record Contract(String fixture, JsonNode network, JsonNode rule) {}

  @PreDestroy
  void close() {
    gateway.stop(0);
    simulator.shutdownNow();
  }
}
