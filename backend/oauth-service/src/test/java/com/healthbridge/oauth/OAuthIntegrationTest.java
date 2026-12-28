package com.healthbridge.oauth;

import com.healthbridge.oauth.identity.IdentityService;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.util.UriComponentsBuilder;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class OAuthIntegrationTest {
  @Container static final MySQLContainer<?> mysql=new MySQLContainer<>(DockerImageName.parse("mysql:8.4@sha256:2eefa37102820b382a2655dd5f0d3c237dc9e7101881cf8606f0552b134676ac").asCompatibleSubstituteFor("mysql"));
  static final String ISSUER="http://127.0.0.1:5173";
  static final String REDIRECT=ISSUER+"/login/oauth2/code/healthbridge";
  static final String CLIENT_SECRET=UUID.randomUUID().toString()+UUID.randomUUID();
  static final String INTROSPECTION_SECRET=UUID.randomUUID().toString()+UUID.randomUUID();
  static final String STORE_SECRET=UUID.randomUUID().toString();
  static final Path STORE=createKey();
  @Autowired MockMvc http;
  @Autowired JdbcTemplate db;
  @Autowired ObjectMapper json;
  @Autowired IdentityService identities;

  @DynamicPropertySource static void config(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url",mysql::getJdbcUrl);
    registry.add("spring.datasource.username",mysql::getUsername);
    registry.add("spring.datasource.password",mysql::getPassword);
    registry.add("healthbridge.oauth.issuer",()->ISSUER);
    registry.add("healthbridge.oauth.redirect-uri",()->REDIRECT);
    registry.add("healthbridge.oauth.client-secret",()->CLIENT_SECRET);
    registry.add("healthbridge.oauth.key-store",()->STORE.toString());
    registry.add("healthbridge.oauth.key-store-password",()->STORE_SECRET);
    registry.add("healthbridge.oauth.active-key",()->"test-key");
    registry.add("healthbridge.oauth.publish-events",()->"false");
    registry.add("HEALTHBRIDGE_CORE_INTROSPECTION_SECRET",()->INTROSPECTION_SECRET);
    registry.add("HEALTHBRIDGE_SECURE_COOKIES",()->"false");
  }

  static Path createKey() {
    try {
      Path folder=Files.createTempDirectory("healthbridge-oauth-key-");
      Path store=folder.resolve("test.p12");
      var process=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin","keytool").toString(),
          "-genkeypair","-alias","test-key","-keyalg","RSA","-keysize","2048","-validity","2",
          "-dname","CN=HealthBridge Test","-storetype","PKCS12","-keystore",store.toString(),
          "-storepass:env","HB_TEST_KEY_PASS","-keypass:env","HB_TEST_KEY_PASS","-noprompt");
      process.environment().put("HB_TEST_KEY_PASS",STORE_SECRET);
      process.redirectErrorStream(true);
      var running=process.start();
      running.getInputStream().transferTo(java.io.OutputStream.nullOutputStream());
      if(running.waitFor()!=0) throw new IllegalStateException("Test key generation failed");
      store.toFile().deleteOnExit(); folder.toFile().deleteOnExit();
      return store;
    } catch(Exception error){throw new IllegalStateException(error);}
  }

  @Test void authorizationCodePkceRefreshAndSuspension() throws Exception {
    String email="oauth-test-"+UUID.randomUUID()+"@example.test", password=UUID.randomUUID().toString();
    String request=json.writeValueAsString(java.util.Map.of("email",email,"password",password));
    String correlation=UUID.randomUUID().toString();
    var created=http.perform(post("/api/v1/auth/register/patient").with(csrf()).header("X-Correlation-ID",correlation)
        .contentType("application/json").content(request)).andExpect(status().isCreated())
        .andExpect(header().string("X-Correlation-ID",correlation)).andReturn();
    String id=json.readTree(created.getResponse().getContentAsString()).get("id").asText();
    assertTrue(new BCryptPasswordEncoder().matches(password,db.queryForObject("SELECT password_hash FROM users WHERE id=?",String.class,id)));
    assertEquals(1,db.queryForObject("SELECT count(*) FROM identity_outbox WHERE user_id=?",Integer.class,id));
    assertEquals(correlation,db.queryForObject("SELECT JSON_UNQUOTE(JSON_EXTRACT(payload,'$.correlationId')) FROM identity_outbox WHERE user_id=?",String.class,id));
    http.perform(post("/api/v1/auth/register/patient").with(csrf()).contentType("application/json").content(request)).andExpect(status().isConflict());
    http.perform(post("/api/v1/auth/register/admin").with(csrf()).contentType("application/json").content(request)).andExpect(status().isBadRequest());
    http.perform(get("/.well-known/openid-configuration")).andExpect(status().isOk()).andExpect(jsonPath("$.issuer").value(ISSUER));
    http.perform(get("/oauth/sign-in")).andExpect(status().isOk());
    var jwks=http.perform(get("/oauth2/jwks")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    var key=(RSAKey)JWKSet.parse(jwks).getKeyByKeyId("test-key");
    assertFalse(key.isPrivate());
    var logged=http.perform(post("/oauth/sign-in").with(csrf()).param("username",email).param("password",password))
        .andExpect(status().is3xxRedirection()).andReturn();
    var session=(MockHttpSession)logged.getRequest().getSession(false);
    assertNotNull(session);
    String verifier=UUID.randomUUID().toString()+UUID.randomUUID();
    String challenge=Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII)));
    String code=authorize(session,challenge);
    var body=http.perform(post("/oauth2/token").with(httpBasic("healthbridge-web",CLIENT_SECRET))
        .param("grant_type","authorization_code").param("code",code).param("redirect_uri",REDIRECT).param("code_verifier",verifier))
        .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    var tokens=json.readTree(body);
    String access=tokens.get("access_token").asText(), refresh=tokens.get("refresh_token").asText();
    var token=NimbusJwtDecoder.withPublicKey(key.toRSAPublicKey()).build().decode(access);
    assertEquals(id,token.getSubject()); assertEquals(ISSUER,token.getIssuer().toString());
    assertTrue(token.getAudience().contains("healthbridge-core")); assertEquals("PATIENT",token.getClaimAsString("role"));
    String renewed=http.perform(post("/oauth2/token").with(httpBasic("healthbridge-web",CLIENT_SECRET))
        .param("grant_type","refresh_token").param("refresh_token",refresh)).andExpect(status().isOk())
        .andReturn().getResponse().getContentAsString();
    var newTokens=json.readTree(renewed);
    assertNotEquals(refresh,newTokens.get("refresh_token").asText());
    http.perform(post("/oauth2/token").with(httpBasic("healthbridge-web",CLIENT_SECRET)).param("grant_type","refresh_token")
        .param("refresh_token",refresh)).andExpect(status().isBadRequest());
    identities.provisionAdministrator("test-admin@example.test",UUID.randomUUID().toString());
    String admin=db.queryForObject("SELECT id FROM users WHERE email='test-admin@example.test'",String.class);
    identities.changeStatus(admin,id,"DISABLED");
    http.perform(post("/oauth2/introspect").with(httpBasic("healthbridge-core-introspection",INTROSPECTION_SECRET))
        .param("token",newTokens.get("access_token").asText())).andExpect(status().isOk()).andExpect(jsonPath("$.active").value(false));
  }

  @Test void registrationRateLimitIsDurable() throws Exception {
    String request=json.writeValueAsString(java.util.Map.of("email","rate-test@example.test","password",UUID.randomUUID().toString()));
    for (int i=0;i<30;i++) {
      http.perform(post("/api/v1/auth/register/admin").servletPath("/api/v1/auth/register/admin")
          .with(csrf()).with(r -> {r.setRemoteAddr("192.0.2.10"); return r;})
          .contentType("application/json").content(request)).andExpect(status().isBadRequest());
    }
    http.perform(post("/api/v1/auth/register/admin").servletPath("/api/v1/auth/register/admin")
        .with(csrf()).with(r -> {r.setRemoteAddr("192.0.2.10"); return r;})
        .contentType("application/json").content(request)).andExpect(status().isTooManyRequests());
  }

  @Test void passwordChangeRotatesIdentityAndRevokesTheSession() throws Exception {
    String email="password-"+UUID.randomUUID()+"@example.test", original=UUID.randomUUID().toString(), replacement=UUID.randomUUID().toString();
    var account=identities.register(email,original,"PATIENT");
    var logged=http.perform(post("/oauth/sign-in").with(csrf()).param("username",email).param("password",original))
        .andExpect(status().is3xxRedirection()).andReturn();
    var session=(MockHttpSession)logged.getRequest().getSession(false);
    http.perform(post("/api/v1/auth/password").session(session).with(csrf()).contentType("application/json")
        .content(json.writeValueAsString(java.util.Map.of("currentPassword","incorrect-password","newPassword",replacement))))
        .andExpect(status().isBadRequest());
    http.perform(post("/api/v1/auth/password").session(session).with(csrf()).contentType("application/json")
        .content(json.writeValueAsString(java.util.Map.of("currentPassword",original,"newPassword",replacement))))
        .andExpect(status().isNoContent());
    assertTrue(session.isInvalid());
    assertEquals(2L,identities.identity(account.id()).identityVersion());
    assertTrue(new BCryptPasswordEncoder().matches(replacement,db.queryForObject("SELECT password_hash FROM users WHERE id=?",String.class,account.id())));
    assertEquals(1,db.queryForObject("SELECT count(*) FROM identity_outbox WHERE user_id=? AND identity_version=2",Integer.class,account.id()));
    assertEquals(1,db.queryForObject("SELECT count(*) FROM identity_audit WHERE subject_id=? AND action='PASSWORD_CHANGED'",Integer.class,account.id()));
  }

  @Test void savedAuthorizeRequestSurvivesWellKnownProbesAndDirectSignInRedirectsToAuthStart() throws Exception {
    String email="redirect-"+UUID.randomUUID()+"@example.test", password=UUID.randomUUID().toString();
    identities.register(email,password,"PATIENT");

    var start=http.perform(get("/api/v1/auth/start"))
        .andExpect(status().isFound())
        .andExpect(redirectedUrl(ISSUER+"/oauth2/authorization/healthbridge"))
        .andReturn();
    assertNotNull(start.getResponse().getRedirectedUrl());

    var begin=http.perform(get("/oauth2/authorization/healthbridge"))
        .andExpect(status().isFound()).andReturn();
    var session=(MockHttpSession)begin.getRequest().getSession(false);
    assertNotNull(session);
    var authUri=URI.create(begin.getResponse().getRedirectedUrl());
    assertEquals(ISSUER,authUri.getScheme()+"://"+authUri.getAuthority());
    assertEquals("/oauth2/authorize",authUri.getPath());
    var authParams=UriComponentsBuilder.fromUri(authUri).build().getQueryParams();

    http.perform(get(authUri).session(session).header("Accept","text/html"))
        .andExpect(status().isFound())
        .andExpect(redirectedUrl("/oauth/sign-in"));

    // Unauthenticated probes (such as Chrome DevTools fetching /.well-known/appspecific/...) must not overwrite the saved /oauth2/authorize request.
    http.perform(get("/.well-known/appspecific/com.chrome.devtools.json").session(session).header("Accept","*/*"))
        .andExpect(status().isUnauthorized());
    http.perform(get("/.well-known/appspecific/com.chrome.devtools.json").session(session).header("Accept","text/html"))
        .andExpect(status().isFound());
    http.perform(get("/favicon.ico").session(session).header("Accept","*/*"))
        .andExpect(status().isUnauthorized());
    http.perform(get("/oauth/nonexistent").session(session).header("Accept","text/html"))
        .andExpect(status().isFound());

    http.perform(post("/oauth/sign-in").session(session).with(csrf())
            .param("username",email).param("password","wrong-password-123"))
        .andExpect(status().isFound())
        .andExpect(redirectedUrl("/oauth/sign-in?error"));

    var logged=http.perform(post("/oauth/sign-in").session(session).with(csrf())
            .param("username",email).param("password",password))
        .andExpect(status().isFound()).andReturn();
    var afterLogin=URI.create(logged.getResponse().getRedirectedUrl());
    assertEquals("/oauth2/authorize",afterLogin.getPath());

    var issued=http.perform(get(afterLogin).session(session))
        .andExpect(status().isFound()).andReturn();
    var callback=URI.create(issued.getResponse().getRedirectedUrl());
    assertEquals(REDIRECT,callback.getScheme()+"://"+callback.getAuthority()+callback.getPath());
    var callbackParams=UriComponentsBuilder.fromUri(callback).build().getQueryParams();
    assertNotNull(callbackParams.getFirst("code"));
    assertEquals(authParams.getFirst("state"),callbackParams.getFirst("state"));

    // Direct sign-in without a saved /oauth2/authorize request starts the PKCE flow on the issuer instead of redirecting to "/".
    http.perform(post("/oauth/sign-in").with(csrf()).param("username",email).param("password",password))
        .andExpect(status().isFound())
        .andExpect(redirectedUrl(ISSUER+"/api/v1/auth/start"));

    // Invalid OAuth callback redirects to the frontend error view instead of a backend 404.
    http.perform(get("/login/oauth2/code/healthbridge").queryParam("code","invalid").queryParam("state","invalid"))
        .andExpect(status().isFound())
        .andExpect(redirectedUrl(ISSUER+"/login?error"));
  }

  private String authorize(MockHttpSession session,String challenge) throws Exception {
    String location=http.perform(get("/oauth2/authorize").session(session).queryParam("response_type","code").queryParam("client_id","healthbridge-web")
        .queryParam("redirect_uri",REDIRECT).queryParam("scope","openid healthcare").queryParam("state",UUID.randomUUID().toString())
        .queryParam("code_challenge",challenge).queryParam("code_challenge_method","S256"))
        .andExpect(status().is3xxRedirection()).andReturn().getResponse().getRedirectedUrl();
    return UriComponentsBuilder.fromUri(URI.create(location)).build().getQueryParams().getFirst("code");
  }
}
