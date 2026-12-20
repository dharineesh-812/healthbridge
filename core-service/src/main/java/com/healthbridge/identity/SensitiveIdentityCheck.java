package com.healthbridge.identity;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Duration;
import java.util.Map;
import org.springframework.http.*;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.filter.OncePerRequestFilter;

class SensitiveIdentityCheck extends OncePerRequestFilter {
  private final RestTemplate http;
  private final String uri;
  private final String secret;

  SensitiveIdentityCheck(String uri,String secret) {
    var factory=new SimpleClientHttpRequestFactory();
    factory.setConnectTimeout(Duration.ofSeconds(2));
    factory.setReadTimeout(Duration.ofSeconds(3));
    http=new RestTemplate(factory);
    this.uri=uri;
    this.secret=secret;
  }

  @Override protected boolean shouldNotFilter(HttpServletRequest request) {
    String path=request.getRequestURI();
    return !(path.startsWith("/api/v1/medical-records") || path.startsWith("/api/v1/research")
        || path.startsWith("/api/v1/admin/") || path.startsWith("/api/v1/doctors/me/appointments/")
        || path.startsWith("/api/v1/doctors/me/shared-medical-records")
        || path.startsWith("/api/v1/consultation-notes/") || path.startsWith("/api/v1/prescriptions/"));
  }

  @Override protected void doFilterInternal(HttpServletRequest request,HttpServletResponse response,FilterChain chain)
      throws ServletException,IOException {
    if (!(SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken token)) {
      chain.doFilter(request,response);
      return;
    }
    var headers=new HttpHeaders();
    headers.setBasicAuth("healthbridge-core-introspection",secret);
    headers.setContentType(MediaType.APPLICATION_FORM_URLENCODED);
    String correlation=org.slf4j.MDC.get("correlationId");
    if (correlation!=null) headers.set("X-Correlation-ID",correlation);
    var form=new LinkedMultiValueMap<String,String>();
    form.add("token",token.getToken().getTokenValue());
    try {
      var result=http.postForObject(uri,new HttpEntity<>(form,headers),Map.class);
      if (result==null || !Boolean.TRUE.equals(result.get("active")) || !token.getName().equals(result.get("sub"))) {
        response.sendError(401,"Identity authorization is no longer active");
        return;
      }
    } catch (RestClientException unavailable) {
      response.sendError(503,"Identity authorization is temporarily unavailable");
      return;
    }
    chain.doFilter(request,response);
  }
}
