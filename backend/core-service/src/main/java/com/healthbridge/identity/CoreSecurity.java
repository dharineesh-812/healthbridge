package com.healthbridge.identity;

import com.healthbridge.infrastructure.cache.EndpointRateLimiter;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.http.HttpMethod;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.*;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.csrf.*;
import org.springframework.web.client.RestTemplate;

@Configuration
@Profile("split-core")
class CoreSecurity {
  @Bean
  JwtDecoder coreJwtDecoder(@Value("${healthbridge.oauth.issuer}") String issuer,
                            @Value("${healthbridge.oauth.jwks}") String jwks,
                            @Value("${healthbridge.oauth.audience}") String audience,
                            @Value("${HEALTHBRIDGE_OAUTH_CONNECT_TIMEOUT:2s}") Duration connectTimeout,
                            @Value("${HEALTHBRIDGE_OAUTH_READ_TIMEOUT:3s}") Duration readTimeout) {
    var factory = new SimpleClientHttpRequestFactory();
    factory.setConnectTimeout(boundDuration(connectTimeout, Duration.ofSeconds(30)));
    factory.setReadTimeout(boundDuration(readTimeout, Duration.ofSeconds(30)));
    var decoder = NimbusJwtDecoder.withJwkSetUri(jwks).jwsAlgorithm(SignatureAlgorithm.RS256)
        .restOperations(new RestTemplate(factory)).build();
    OAuth2TokenValidator<Jwt> audienceValidator = jwt -> jwt.getAudience()!=null && jwt.getAudience().contains(audience)
        ? OAuth2TokenValidatorResult.success()
        : OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token","Invalid token audience",null));
    decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(JwtValidators.createDefaultWithIssuer(issuer),audienceValidator));
    return decoder;
  }

  private static Duration boundDuration(Duration value, Duration max) {
    if (value == null || value.isZero() || value.isNegative()) return Duration.ofSeconds(2);
    return value.compareTo(max) > 0 ? max : value;
  }

  @Bean
  SecurityFilterChain coreSecurityFilterChain(HttpSecurity http, JwtDecoder decoder, JdbcTemplate db,
                                  EndpointRateLimiter limits,
      @Value("${HEALTHBRIDGE_CORE_INTROSPECTION_URI}") String introspectionUri,
      @Value("${HEALTHBRIDGE_CORE_INTROSPECTION_SECRET}") String introspectionSecret,
      @Value("${HEALTHBRIDGE_OAUTH_CONNECT_TIMEOUT:2s}") Duration connectTimeout,
      @Value("${HEALTHBRIDGE_OAUTH_READ_TIMEOUT:3s}") Duration readTimeout,
      @Value("${HEALTHBRIDGE_OAUTH_INTROSPECTION_MAX_ATTEMPTS:1}") int maxAttempts,
      @Value("${HEALTHBRIDGE_OAUTH_INTROSPECTION_RETRY_DELAY:1500ms}") Duration retryDelay,
      @Value("${HEALTHBRIDGE_SECURE_COOKIES:true}") boolean secure,
      @Value("${healthbridge.public-demo.read-only:false}") boolean readOnly) throws Exception {
    var cookie = new CookieCsrfTokenRepository();
    cookie.setCookiePath("/");
    cookie.setCookieCustomizer(builder -> builder.secure(secure).sameSite("Strict"));
    var scopes = new JwtGrantedAuthoritiesConverter();
    return http.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .csrf(csrf -> csrf.csrfTokenRepository(cookie).csrfTokenRequestHandler(new CsrfTokenRequestAttributeHandler()))
        .addFilterAfter(limits.filter(), BearerTokenAuthenticationFilter.class)
        .addFilterAfter(new CoreOnboardingCheck(db), BearerTokenAuthenticationFilter.class)
        .addFilterAfter(new SensitiveIdentityCheck(introspectionUri,introspectionSecret,
            boundDuration(connectTimeout, Duration.ofSeconds(30)),
            boundDuration(readTimeout, Duration.ofSeconds(30)),
            Math.max(1, Math.min(3, maxAttempts)),
            boundDuration(retryDelay, Duration.ofSeconds(5))), BearerTokenAuthenticationFilter.class)
        .authorizeHttpRequests(access -> {
          if (readOnly) {
            access.requestMatchers(HttpMethod.POST,"/api/v1/discovery/match").permitAll();
            for (HttpMethod method : List.of(HttpMethod.POST,HttpMethod.PUT,HttpMethod.PATCH,HttpMethod.DELETE))
              access.requestMatchers(method,"/api/**").denyAll();
          }
          access.requestMatchers("/api/v1/admin/**","/api/v1/prometheus").hasRole("ADMIN")
              .requestMatchers("/api/v1/doctors/me/**").hasRole("DOCTOR")
              .requestMatchers("/api/v1/insurance/**","/api/v1/appointments","/api/v1/appointments/**",
                  "/api/v1/waitlist/**","/api/v1/slots/*/waitlist").hasRole("PATIENT")
              .requestMatchers(HttpMethod.GET,"/api/v1/doctors","/api/v1/doctors/**","/api/v1/hospitals",
                  "/api/v1/hospitals/**","/api/v1/affiliations/*/slots","/api/v1/affiliations/*/slot-dates",
                  "/api/v1/slots/*","/api/v1/specializations").permitAll()
              .requestMatchers("/api/v1/discovery/match","/api/v1/health","/api/v1/health/liveness",
                  "/api/v1/health/readiness","/api/v1/auth/csrf","/swagger-ui/**","/swagger-ui.html","/v3/api-docs/**","/error").permitAll()
              .anyRequest().authenticated();
        })
        .oauth2ResourceServer(resource -> resource.jwt(jwt -> jwt.decoder(decoder).jwtAuthenticationConverter(token -> {
          UUID id;
          try { id=UUID.fromString(token.getSubject()); }
          catch (IllegalArgumentException | NullPointerException invalid) { throw new BadCredentialsException("Invalid identity subject"); }
          var role=token.getClaimAsString("role");
          long version;
          try { version=Long.parseLong(token.getClaimAsString("identity_version")); }
          catch (NumberFormatException invalid) { throw new BadCredentialsException("Invalid identity version"); }
          var granted=scopes.convert(token);
          if (version<1 || granted==null || granted.stream().noneMatch(a -> a.getAuthority().equals("SCOPE_healthcare")))
            throw new BadCredentialsException("Invalid identity scope or version");
          boolean active=Boolean.TRUE.equals(db.queryForObject("""
              SELECT EXISTS(SELECT 1 FROM users WHERE id=? AND status='ACTIVE' AND role=? AND identity_version=?)
              """,Boolean.class,id,role,version));
          if (!active) throw new BadCredentialsException("Inactive or unsynchronized identity");
          var authorities=new java.util.ArrayList<org.springframework.security.core.GrantedAuthority>(granted);
          authorities.add(new SimpleGrantedAuthority("ROLE_"+role));
          return new JwtAuthenticationToken(token,authorities);
        }))).build();
  }
}
