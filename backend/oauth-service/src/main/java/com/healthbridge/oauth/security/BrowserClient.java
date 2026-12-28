package com.healthbridge.oauth.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.net.URI;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.*;
import org.springframework.security.oauth2.client.registration.*;
import org.springframework.security.oauth2.client.web.*;
import org.springframework.security.oauth2.core.*;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.util.WebUtils;
import com.healthbridge.oauth.identity.IdentityService;

@Configuration
class BrowserClient {
  @Bean
  ClientRegistrationRepository browserRegistration(@Value("${healthbridge.oauth.issuer}") String issuer,
      @Value("${HEALTHBRIDGE_OAUTH_INTERNAL_URL:${healthbridge.oauth.issuer}}") String internal,
      @Value("${healthbridge.oauth.redirect-uri}") String redirect,
      @Value("${healthbridge.oauth.client-secret}") String secret) {
    var registration = ClientRegistration.withRegistrationId("healthbridge")
        .clientId("healthbridge-web").clientSecret(secret)
        .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
        .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
        .redirectUri(redirect).scope("openid","healthcare")
        .authorizationUri(issuer + "/oauth2/authorize").tokenUri(internal + "/oauth2/token")
        .jwkSetUri(internal + "/oauth2/jwks").issuerUri(issuer)
        .userInfoUri(internal + "/userinfo").userNameAttributeName("sub").clientName("HealthBridge").build();
    return new InMemoryClientRegistrationRepository(registration);
  }

  @Bean
  OAuth2AuthorizedClientRepository browserSessions() { return new HttpSessionOAuth2AuthorizedClientRepository(); }

  @Bean
  OAuth2AuthorizedClientManager browserTokens(ClientRegistrationRepository registrations,
                                             OAuth2AuthorizedClientRepository sessions) {
    var manager = new DefaultOAuth2AuthorizedClientManager(registrations,sessions);
    manager.setAuthorizedClientProvider(OAuth2AuthorizedClientProviderBuilder.builder().refreshToken().build());
    return manager;
  }
}

@RestController
class BrowserSessionApi {
  private final OAuth2AuthorizedClientManager tokens;
  private final OAuth2AuthorizedClientRepository sessions;
  private final OAuth2AuthorizationService grants;
  private final IdentityService identities;
  private final String issuer;
  private final boolean secureCookies;

  BrowserSessionApi(OAuth2AuthorizedClientManager tokens, OAuth2AuthorizedClientRepository sessions,
                    OAuth2AuthorizationService grants, IdentityService identities,
                    @Value("${healthbridge.oauth.issuer}") String issuer,
                    @Value("${HEALTHBRIDGE_SECURE_COOKIES:true}") boolean secureCookies) {
    this.tokens = tokens;
    this.sessions = sessions;
    this.grants = grants;
    this.identities = identities;
    this.issuer = issuer.replaceAll("/+$", "");
    this.secureCookies = secureCookies;
  }

  @GetMapping("/api/v1/auth/start")
  ResponseEntity<Void> start() {
    return ResponseEntity.status(HttpStatus.FOUND).location(URI.create(issuer + "/oauth2/authorization/healthbridge")).build();
  }

  @PostMapping("/api/v1/auth/refresh")
  ResponseEntity<Map<String,String>> refresh(Authentication principal, HttpServletRequest request, HttpServletResponse response) {
    var session = request.getSession(false);
    if (session == null || !"ACTIVE".equals(identities.identity(principal.getName()).status()))
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
    synchronized (WebUtils.getSessionMutex(session)) {
      try {
        var client = tokens.authorize(OAuth2AuthorizeRequest.withClientRegistrationId("healthbridge").principal(principal)
            .attribute(HttpServletRequest.class.getName(),request).attribute(HttpServletResponse.class.getName(),response).build());
        if (client == null || grants.findByToken(client.getAccessToken().getTokenValue(),
            org.springframework.security.oauth2.server.authorization.OAuth2TokenType.ACCESS_TOKEN)==null)
          throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,"Session expired");
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("accessToken",client.getAccessToken().getTokenValue()));
      } catch (OAuth2AuthorizationException invalid) {
        throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,"Session expired");
      }
    }
  }

  @PostMapping("/api/v1/auth/logout")
  ResponseEntity<Void> logout(Authentication principal,HttpServletRequest request,HttpServletResponse response) {
    var client = sessions.<OAuth2AuthorizedClient>loadAuthorizedClient("healthbridge",principal,request);
    if (client != null && client.getRefreshToken() != null) {
      var grant = grants.findByToken(client.getRefreshToken().getTokenValue(),org.springframework.security.oauth2.server.authorization.OAuth2TokenType.REFRESH_TOKEN);
      if (grant != null) grants.remove(grant);
    }
    sessions.removeAuthorizedClient("healthbridge",principal,request,response);
    identities.auditSession(principal.getName(),"LOGOUT");
    new SecurityContextLogoutHandler().logout(request,response,principal);
    var cleared = ResponseCookie.from("HB_OAUTH_SESSION", "").path("/").maxAge(0)
        .httpOnly(true).secure(secureCookies).sameSite("Lax").build();
    return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, cleared.toString()).build();
  }
}
