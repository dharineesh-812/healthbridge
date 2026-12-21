package com.healthbridge.identity;

import com.healthbridge.infrastructure.cache.EndpointRateLimiter;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.csrf.*;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

@Configuration
@Profile("!split-core")
class SecurityConfig {
  @Bean
  BCryptPasswordEncoder passwords() {
    return new BCryptPasswordEncoder(12);
  }

  @Bean
  SecurityFilterChain security(HttpSecurity http, TokenService tokens, Accounts accounts, EndpointRateLimiter limits,
      @Value("${HEALTHBRIDGE_SECURE_COOKIES:true}") boolean secureCookies,
      @Value("${healthbridge.public-demo.read-only:false}") boolean readOnlyDemo,
      @Value("${HEALTHBRIDGE_ALLOWED_ORIGINS:}") String configuredOrigins)
      throws Exception {
    var cookie = new CookieCsrfTokenRepository();
    cookie.setCookiePath("/");
    cookie.setCookieCustomizer(builder -> builder.secure(secureCookies).sameSite("Strict"));
    var csrf = new CsrfTokenRequestAttributeHandler();
    var origins = ReleaseConfiguration.origins(configuredOrigins);
    if (!origins.isEmpty()) {
      var policy = new CorsConfiguration();
      policy.setAllowedOrigins(origins);
      policy.setAllowedMethods(List.of("GET", "HEAD", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
      policy.setAllowedHeaders(List.of("Authorization", "Content-Type", "X-XSRF-TOKEN", "Idempotency-Key", "X-Correlation-ID"));
      policy.setExposedHeaders(List.of("Retry-After", "X-Correlation-ID"));
      policy.setAllowCredentials(true);
      var source = new UrlBasedCorsConfigurationSource();
      source.registerCorsConfiguration("/api/**", policy);
      http.cors(cors -> cors.configurationSource(source));
    }
    return http.sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .csrf(c -> c.csrfTokenRepository(cookie).csrfTokenRequestHandler(csrf))
        .headers(h -> h.referrerPolicy(referrer -> referrer.policy(ReferrerPolicy.NO_REFERRER)))
        .addFilterAfter(limits.filter(),org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter.class)
        .authorizeHttpRequests(
            a -> {
                if (readOnlyDemo) {
                  a.requestMatchers(HttpMethod.POST, "/api/v1/auth/login", "/api/v1/auth/refresh", "/api/v1/auth/logout",
                          "/api/v1/discovery/match").permitAll();
                  for (HttpMethod write : List.of(HttpMethod.POST, HttpMethod.PUT, HttpMethod.PATCH, HttpMethod.DELETE)) {
                    a.requestMatchers(write, "/api/**").denyAll();
                  }
                }
                a.requestMatchers("/api/v1/admin/**")
                    .hasRole("ADMIN")
                    .requestMatchers("/api/v1/prometheus")
                    .hasRole("ADMIN")
                    .requestMatchers("/api/v1/doctors/me/**")
                    .hasRole("DOCTOR")
                    .requestMatchers("/api/v1/insurance/**", "/api/v1/appointments", "/api/v1/appointments/**", "/api/v1/waitlist/**", "/api/v1/slots/*/waitlist")
                    .hasRole("PATIENT")
                    .requestMatchers(
                        org.springframework.http.HttpMethod.GET,
                        "/api/v1/doctors",
                        "/api/v1/doctors/**",
                        "/api/v1/hospitals",
                        "/api/v1/hospitals/**",
                        "/api/v1/affiliations/*/slots",
                        "/api/v1/affiliations/*/slot-dates",
                        "/api/v1/slots/*",
                        "/api/v1/specializations")
                    .permitAll()
                    .requestMatchers("/api/v1/discovery/match")
                    .permitAll()
                    .requestMatchers(
                        "/api/v1/health",
                        "/api/v1/health/liveness",
                        "/api/v1/health/readiness",
                        "/api/v1/auth/csrf",
                        "/api/v1/auth/register/**",
                        "/api/v1/auth/login",
                        "/api/v1/auth/refresh",
                        "/api/v1/auth/logout",
                        "/swagger-ui/**",
                        "/swagger-ui.html",
                        "/v3/api-docs/**",
                        "/error")
                    .permitAll()
                    .anyRequest()
                    .authenticated();
            })
        .oauth2ResourceServer(
            r ->
                r.jwt(
                    j ->
                        j.decoder(value -> tokens.decode(value, "access"))
                            .jwtAuthenticationConverter(
                                jwt -> {
                                  var account =
                                      accounts
                                          .findById(UUID.fromString(jwt.getSubject()))
                                          .filter(u -> u.status.equals("ACTIVE"))
                                          .orElseThrow(
                                              () ->
                                                  new org.springframework.security.authentication
                                                      .BadCredentialsException("Inactive account"));
                                  return new JwtAuthenticationToken(
                                      jwt,
                                      List.of(new SimpleGrantedAuthority("ROLE_" + account.role)));
                                })))
        .build();
  }
}
