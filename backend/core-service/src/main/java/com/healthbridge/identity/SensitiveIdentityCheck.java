package com.healthbridge.identity;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import org.springframework.http.*;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.filter.OncePerRequestFilter;

class SensitiveIdentityCheck extends OncePerRequestFilter {
  private static final Set<Integer> TRANSIENT_STATUSES = Set.of(502, 503, 504);
  private final RestTemplate http;
  private final String uri;
  private final String secret;
  private final int maxAttempts;
  private final Duration retryDelay;

  SensitiveIdentityCheck(String uri, String secret) {
    this(uri, secret, Duration.ofSeconds(2), Duration.ofSeconds(3), 1, Duration.ofMillis(1500));
  }

  SensitiveIdentityCheck(String uri, String secret, Duration connectTimeout, Duration readTimeout,
      int maxAttempts, Duration retryDelay) {
    this(buildRestTemplate(connectTimeout, readTimeout), uri, secret, maxAttempts, retryDelay);
  }

  SensitiveIdentityCheck(RestTemplate http, String uri, String secret, int maxAttempts, Duration retryDelay) {
    this.http = http;
    this.uri = uri;
    this.secret = secret;
    this.maxAttempts = Math.max(1, Math.min(3, maxAttempts));
    this.retryDelay = retryDelay == null || retryDelay.isNegative() ? Duration.ZERO : retryDelay;
  }

  private static RestTemplate buildRestTemplate(Duration connectTimeout, Duration readTimeout) {
    var factory = new SimpleClientHttpRequestFactory();
    factory.setConnectTimeout(connectTimeout);
    factory.setReadTimeout(readTimeout);
    return new RestTemplate(factory);
  }

  @Override protected boolean shouldNotFilter(HttpServletRequest request) {
    String path = request.getRequestURI();
    return !(path.startsWith("/api/v1/medical-records") || path.startsWith("/api/v1/research")
        || path.startsWith("/api/v1/admin/") || path.startsWith("/api/v1/doctors/me/appointments/")
        || path.startsWith("/api/v1/doctors/me/shared-medical-records")
        || path.startsWith("/api/v1/consultation-notes/") || path.startsWith("/api/v1/prescriptions/"));
  }

  @Override protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    if (!(SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken token)) {
      chain.doFilter(request, response);
      return;
    }
    var headers = new HttpHeaders();
    headers.setBasicAuth("healthbridge-core-introspection", secret);
    headers.setContentType(MediaType.APPLICATION_FORM_URLENCODED);
    String correlation = org.slf4j.MDC.get("correlationId");
    if (correlation != null) headers.set("X-Correlation-ID", correlation);
    var form = new LinkedMultiValueMap<String, String>();
    form.add("token", token.getToken().getTokenValue());
    var entity = new HttpEntity<>(form, headers);

    Map<?, ?> result = null;
    for (int attempt = 1; attempt <= maxAttempts; attempt++) {
      try {
        result = http.postForObject(uri, entity, Map.class);
        break;
      } catch (RestClientException unavailable) {
        boolean retryable = unavailable instanceof ResourceAccessException
            || (unavailable instanceof HttpServerErrorException serverError
                && TRANSIENT_STATUSES.contains(serverError.getStatusCode().value()));
        if (!retryable || attempt == maxAttempts) {
          response.sendError(503, "Identity authorization is temporarily unavailable");
          return;
        }
        try {
          if (!retryDelay.isZero()) Thread.sleep(retryDelay.toMillis());
        } catch (InterruptedException interrupted) {
          Thread.currentThread().interrupt();
          response.sendError(503, "Identity authorization is temporarily unavailable");
          return;
        }
      }
    }

    if (result == null || !Boolean.TRUE.equals(result.get("active")) || !token.getName().equals(result.get("sub"))) {
      response.sendError(401, "Identity authorization is no longer active");
      return;
    }
    chain.doFilter(request, response);
  }
}
