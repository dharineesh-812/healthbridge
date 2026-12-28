package com.healthbridge.oauth.security;

import com.healthbridge.oauth.identity.IdentityService;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.SecurityContext;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.core.*;
import org.springframework.security.oauth2.core.oidc.OidcScopes;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestCustomizers;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizedClientRepository;
import org.springframework.security.oauth2.core.oidc.user.OidcUserAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.authorization.*;
import org.springframework.security.oauth2.server.authorization.client.*;
import org.springframework.security.config.annotation.web.configuration.OAuth2AuthorizationServerConfiguration;
import org.springframework.security.config.annotation.web.configurers.oauth2.server.authorization.OAuth2AuthorizationServerConfigurer;
import org.springframework.security.oauth2.server.authorization.settings.*;
import org.springframework.security.oauth2.server.authorization.token.*;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.LoginUrlAuthenticationEntryPoint;
import org.springframework.security.web.authentication.SavedRequestAwareAuthenticationSuccessHandler;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.security.web.savedrequest.HttpSessionRequestCache;
import org.springframework.security.web.savedrequest.NullRequestCache;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.AndRequestMatcher;
import org.springframework.security.web.util.matcher.MediaTypeRequestMatcher;

@Configuration
class OAuthSecurity {
  @Bean
  PasswordEncoder passwords() { return new BCryptPasswordEncoder(12); }

  @Bean
  HttpSessionRequestCache authorizationRequestCache() {
    var cache = new HttpSessionRequestCache();
    cache.setRequestMatcher(new AndRequestMatcher(
        PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.GET, "/oauth2/authorize"),
        new MediaTypeRequestMatcher(MediaType.TEXT_HTML)));
    return cache;
  }

  @Bean @Order(1)
  SecurityFilterChain authorizationServer(HttpSecurity http, IdentityRateLimits limits,
      HttpSessionRequestCache authorizationRequestCache) throws Exception {
    var configurer = new OAuth2AuthorizationServerConfigurer();
    return http.securityMatcher(configurer.getEndpointsMatcher())
        .addFilterBefore(limits.filter(), org.springframework.security.web.csrf.CsrfFilter.class)
        .with(configurer, config -> config.oidc(Customizer.withDefaults()))
        .requestCache(cache -> cache.requestCache(authorizationRequestCache))
        .authorizeHttpRequests(requests -> requests.anyRequest().authenticated())
        .exceptionHandling(errors -> errors.defaultAuthenticationEntryPointFor(
            new LoginUrlAuthenticationEntryPoint("/oauth/sign-in"), new MediaTypeRequestMatcher(MediaType.TEXT_HTML)))
        .oauth2ResourceServer(resource -> resource.jwt(Customizer.withDefaults()))
        .build();
  }

  @Bean @Order(2)
  SecurityFilterChain application(HttpSecurity http,
      ClientRegistrationRepository registrations, OAuth2AuthorizedClientRepository authorizedClients,
      IdentityService identities, IdentityRateLimits limits,
      HttpSessionRequestCache authorizationRequestCache,
      @Value("${healthbridge.oauth.issuer}") String issuer,
      @Value("${HEALTHBRIDGE_SECURE_COOKIES:true}") boolean secure) throws Exception {
    String base = issuer.replaceAll("/+$", "");
    var cookie = new CookieCsrfTokenRepository();
    cookie.setCookiePath("/");
    cookie.setCookieCustomizer(builder -> builder.secure(secure).sameSite("Lax"));
    var resolver = new DefaultOAuth2AuthorizationRequestResolver(registrations,"/oauth2/authorization");
    resolver.setAuthorizationRequestCustomizer(OAuth2AuthorizationRequestCustomizers.withPkce());
    var formSuccess = new SavedRequestAwareAuthenticationSuccessHandler();
    formSuccess.setRequestCache(authorizationRequestCache);
    formSuccess.setDefaultTargetUrl(base + "/api/v1/auth/start");
    var browserSuccess = new SavedRequestAwareAuthenticationSuccessHandler();
    browserSuccess.setDefaultTargetUrl(base + "/dashboard");
    browserSuccess.setAlwaysUseDefaultTargetUrl(true);
    return http.addFilterBefore(limits.filter(),org.springframework.security.web.csrf.CsrfFilter.class)
        .requestCache(cache -> cache.requestCache(new NullRequestCache()))
        .csrf(csrf -> csrf.csrfTokenRepository(cookie)
            .csrfTokenRequestHandler(new CsrfTokenRequestAttributeHandler()))
        .authorizeHttpRequests(requests -> requests
            .requestMatchers("/oauth/sign-in", "/api/v1/auth/csrf", "/api/v1/auth/start", "/api/v1/auth/register/**",
                "/oauth2/authorization/**", "/login/oauth2/code/**",
                "/actuator/health", "/actuator/health/**", "/error").permitAll()
            .requestMatchers("/api/v1/auth/admin/**").hasRole("ADMIN")
            .anyRequest().authenticated())
        .exceptionHandling(errors -> errors.defaultAuthenticationEntryPointFor(
            new org.springframework.security.web.authentication.HttpStatusEntryPoint(org.springframework.http.HttpStatus.UNAUTHORIZED),
            PathPatternRequestMatcher.withDefaults().matcher("/api/v1/auth/**")))
        .formLogin(form -> form.loginPage("/oauth/sign-in").loginProcessingUrl("/oauth/sign-in")
            .successHandler(formSuccess).permitAll())
        .oauth2Login(login -> login.authorizationEndpoint(endpoint -> endpoint.authorizationRequestResolver(resolver))
            .authorizedClientRepository(authorizedClients)
            .failureUrl(base + "/login?error")
            .userInfoEndpoint(info -> info.userAuthoritiesMapper(authorities -> {
              var mapped = new java.util.HashSet<org.springframework.security.core.GrantedAuthority>(authorities);
              for (var authority : authorities) {
                if (authority instanceof OidcUserAuthority oidc) {
                  var identity = identities.identity(oidc.getIdToken().getSubject());
                  if ("ACTIVE".equals(identity.status())) mapped.add(new SimpleGrantedAuthority("ROLE_" + identity.role()));
                }
              }
              return mapped;
            })).successHandler((request,response,authentication) -> {
              identities.auditSession(authentication.getName(),"LOGIN_SUCCEEDED");
              browserSuccess.onAuthenticationSuccess(request,response,authentication);
            }))
        .logout(logout -> logout.logoutUrl("/oauth/sign-out").invalidateHttpSession(true)
            .deleteCookies("HB_OAUTH_SESSION").logoutSuccessUrl(base + "/login"))
        .build();
  }

  @Bean
  RegisteredClientRepository clients(JdbcTemplate db) { return new JdbcRegisteredClientRepository(db); }

  @Bean
  OAuth2AuthorizationService authorizations(JdbcTemplate db, RegisteredClientRepository clients) {
    return new JdbcOAuth2AuthorizationService(db, clients);
  }

  @Bean
  OAuth2AuthorizationConsentService consents(JdbcTemplate db, RegisteredClientRepository clients) {
    return new JdbcOAuth2AuthorizationConsentService(db, clients);
  }

  @Bean
  AuthorizationServerSettings settings(@Value("${healthbridge.oauth.issuer}") String issuer) {
    return AuthorizationServerSettings.builder().issuer(issuer).build();
  }

  @Bean
  JwtDecoder jwtDecoder(JWKSource<SecurityContext> keys) {
    return OAuth2AuthorizationServerConfiguration.jwtDecoder(keys);
  }

  @Bean
  OAuth2TokenCustomizer<JwtEncodingContext> claims(IdentityService identities,
      @Value("${healthbridge.oauth.audience}") String audience,
      @Value("${healthbridge.oauth.active-key}") String key) {
    return context -> {
      if (AuthorizationGrantType.CLIENT_CREDENTIALS.equals(context.getAuthorizationGrantType()))
        throw new OAuth2AuthenticationException(OAuth2ErrorCodes.UNAUTHORIZED_CLIENT);
      context.getJwsHeader().keyId(key);
      var identity = identities.identity(context.getPrincipal().getName());
      if (!"ACTIVE".equals(identity.status())) throw new OAuth2AuthenticationException(OAuth2ErrorCodes.INVALID_GRANT);
      context.getClaims().subject(identity.id());
      if (OAuth2TokenType.ACCESS_TOKEN.equals(context.getTokenType())) {
        context.getClaims().audience(new java.util.ArrayList<>(List.of(audience))).claim("role", identity.role())
            .claim("identity_version", Long.toString(identity.identityVersion()));
      }
    };
  }

  @Bean
  ApplicationRunner provision(RegisteredClientRepository clients, PasswordEncoder passwords, IdentityService identities,
      @Value("${healthbridge.oauth.redirect-uri}") String redirect,
      @Value("${healthbridge.oauth.client-secret}") String secret,
      @Value("${HEALTHBRIDGE_CORE_INTROSPECTION_SECRET}") String introspectionSecret,
      @Value("${HEALTHBRIDGE_ADMIN_EMAIL:}") String adminEmail,
      @Value("${HEALTHBRIDGE_ADMIN_PASSWORD:}") String adminPassword) {
    return args -> {
      if (secret.length() < 32) throw new IllegalArgumentException("OAuth client secret must be at least 32 characters");
      var existing = clients.findByClientId("healthbridge-web");
      if (existing == null) {
        clients.save(RegisteredClient.withId(UUID.randomUUID().toString()).clientId("healthbridge-web")
            .clientSecret(passwords.encode(secret)).clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
            .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
            .authorizationGrantType(AuthorizationGrantType.REFRESH_TOKEN)
            .redirectUri(redirect).scope(OidcScopes.OPENID).scope("healthcare")
            .clientSettings(ClientSettings.builder().requireProofKey(true).requireAuthorizationConsent(false).build())
            .tokenSettings(TokenSettings.builder().accessTokenTimeToLive(Duration.ofMinutes(5))
                .refreshTokenTimeToLive(Duration.ofDays(7)).reuseRefreshTokens(false).build()).build());
      } else if (!existing.getRedirectUris().equals(java.util.Set.of(redirect)) || !passwords.matches(secret, existing.getClientSecret())) {
        throw new IllegalStateException("Registered OAuth client differs from configured redirect or secret");
      }
      if (introspectionSecret.length() < 32) throw new IllegalArgumentException("Core introspection secret requires at least 32 characters");
      var introspection = clients.findByClientId("healthbridge-core-introspection");
      if (introspection == null) {
        clients.save(RegisteredClient.withId(UUID.randomUUID().toString()).clientId("healthbridge-core-introspection")
            .clientSecret(passwords.encode(introspectionSecret)).clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
            .authorizationGrantType(AuthorizationGrantType.CLIENT_CREDENTIALS).scope("identity-introspection").build());
      } else if (!passwords.matches(introspectionSecret,introspection.getClientSecret())) {
        throw new IllegalStateException("Core introspection client secret differs from persisted registration");
      }
      if (!adminEmail.isBlank() || !adminPassword.isBlank()) identities.provisionAdministrator(adminEmail, adminPassword);
    };
  }
}
