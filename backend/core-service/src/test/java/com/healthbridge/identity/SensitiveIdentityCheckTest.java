package com.healthbridge.identity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

class SensitiveIdentityCheckTest {
  private final String subject = UUID.randomUUID().toString();

  @AfterEach
  void clearContext() {
    SecurityContextHolder.clearContext();
  }

  private void authenticate() {
    Jwt jwt = Jwt.withTokenValue("synthetic-token")
        .header("alg", "RS256")
        .subject(subject)
        .issuedAt(Instant.now())
        .expiresAt(Instant.now().plusSeconds(300))
        .build();
    SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
  }

  private MockHttpServletRequest sensitiveRequest() {
    return new MockHttpServletRequest("GET", "/api/v1/medical-records/me");
  }

  @Test
  void retriesOnceOnTransientFailureAndAllowsActiveSubject() throws Exception {
    authenticate();
    RestTemplate http = mock(RestTemplate.class);
    when(http.postForObject(eq("https://oauth.example/oauth2/introspect"), any(HttpEntity.class), eq(Map.class)))
        .thenThrow(new ResourceAccessException("cold start"))
        .thenReturn(Map.of("active", true, "sub", subject));

    var filter = new SensitiveIdentityCheck(http, "https://oauth.example/oauth2/introspect", "secret", 2, Duration.ZERO);
    var response = new MockHttpServletResponse();
    var chain = new MockFilterChain();

    filter.doFilter(sensitiveRequest(), response, chain);

    assertEquals(200, response.getStatus());
    verify(http, times(2)).postForObject(eq("https://oauth.example/oauth2/introspect"), any(HttpEntity.class), eq(Map.class));
  }

  @Test
  void failsClosedWith503AfterBoundedRetriesOn503() throws Exception {
    authenticate();
    RestTemplate http = mock(RestTemplate.class);
    when(http.postForObject(eq("https://oauth.example/oauth2/introspect"), any(HttpEntity.class), eq(Map.class)))
        .thenThrow(new HttpServerErrorException(HttpStatus.SERVICE_UNAVAILABLE));

    var filter = new SensitiveIdentityCheck(http, "https://oauth.example/oauth2/introspect", "secret", 2, Duration.ZERO);
    var response = new MockHttpServletResponse();

    filter.doFilter(sensitiveRequest(), response, new MockFilterChain());

    assertEquals(503, response.getStatus());
    verify(http, times(2)).postForObject(eq("https://oauth.example/oauth2/introspect"), any(HttpEntity.class), eq(Map.class));
  }

  @Test
  void doesNotRetryOnNonTransientClientError() throws Exception {
    authenticate();
    RestTemplate http = mock(RestTemplate.class);
    when(http.postForObject(eq("https://oauth.example/oauth2/introspect"), any(HttpEntity.class), eq(Map.class)))
        .thenThrow(new HttpClientErrorException(HttpStatus.UNAUTHORIZED));

    var filter = new SensitiveIdentityCheck(http, "https://oauth.example/oauth2/introspect", "secret", 3, Duration.ZERO);
    var response = new MockHttpServletResponse();

    filter.doFilter(sensitiveRequest(), response, new MockFilterChain());

    assertEquals(503, response.getStatus());
    verify(http, times(1)).postForObject(eq("https://oauth.example/oauth2/introspect"), any(HttpEntity.class), eq(Map.class));
  }

  @Test
  void rejectsInactiveOrMismatchedSubjectWith401() throws Exception {
    authenticate();
    RestTemplate http = mock(RestTemplate.class);
    when(http.postForObject(eq("https://oauth.example/oauth2/introspect"), any(HttpEntity.class), eq(Map.class)))
        .thenReturn(Map.of("active", false, "sub", subject));

    var filter = new SensitiveIdentityCheck(http, "https://oauth.example/oauth2/introspect", "secret", 2, Duration.ZERO);
    var response = new MockHttpServletResponse();

    filter.doFilter(sensitiveRequest(), response, new MockFilterChain());

    assertEquals(401, response.getStatus());
    verify(http, times(1)).postForObject(eq("https://oauth.example/oauth2/introspect"), any(HttpEntity.class), eq(Map.class));
  }
}
