package com.healthbridge.identity;

import java.util.*;
import org.springframework.context.annotation.*;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.csrf.*;

@Configuration
class SecurityConfig {
  @Bean
  BCryptPasswordEncoder passwords() {
    return new BCryptPasswordEncoder(12);
  }

  @Bean
  SecurityFilterChain security(HttpSecurity http, TokenService tokens, Accounts accounts)
      throws Exception {
    var cookie = CookieCsrfTokenRepository.withHttpOnlyFalse();
    cookie.setCookiePath("/");
    var csrf = new CsrfTokenRequestAttributeHandler();
    return http.sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .csrf(c -> c.csrfTokenRepository(cookie).csrfTokenRequestHandler(csrf))
        .authorizeHttpRequests(
            a ->
                a.requestMatchers("/api/v1/admin/**")
                    .hasRole("ADMIN")
                    .requestMatchers("/api/v1/doctors/me/**")
                    .hasRole("DOCTOR")
                    .requestMatchers("/api/v1/appointments", "/api/v1/appointments/**", "/api/v1/waitlist/**", "/api/v1/slots/*/waitlist")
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
                    .authenticated())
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
