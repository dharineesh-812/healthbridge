package com.healthbridge.identity;

import static org.junit.jupiter.api.Assertions.*;

import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.*;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;

@SpringBootTest(
    properties = {
      "HEALTHBRIDGE_JWT_SECRET=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
      "HEALTHBRIDGE_ADMIN_EMAIL=",
      "HEALTHBRIDGE_ADMIN_PASSWORD=",
      "healthbridge.appointments.scheduling-enabled=false"
    })
@Testcontainers
@org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
class IdentityIntegrationTest {
  @Container static PostgreSQLContainer<?> pg = new PostgreSQLContainer<>("postgres:17");

  @DynamicPropertySource
  static void datasource(DynamicPropertyRegistry r) {
    r.add("spring.datasource.url", pg::getJdbcUrl);
    r.add("spring.datasource.username", pg::getUsername);
    r.add("spring.datasource.password", pg::getPassword);
  }

  @Autowired IdentityService service;
  @Autowired TokenService tokens;
  @Autowired org.springframework.test.web.servlet.MockMvc http;

  @Test
  void routesEnforceAuthenticationOwnershipAndCsrf() throws Exception {
    var user = service.create("authorization@example.test", "Unique test passphrase", "PATIENT");
    var token = tokens.issue(user, "access", java.time.Duration.ofMinutes(5));
    var get =
        org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(
            "/api/v1/admin/users");
    http.perform(get.header("Authorization", "Bearer " + token))
        .andExpect(
            org.springframework.test.web.servlet.result.MockMvcResultMatchers.status()
                .isForbidden());
    http.perform(
            org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(
                "/api/v1/auth/me"))
        .andExpect(
            org.springframework.test.web.servlet.result.MockMvcResultMatchers.status()
                .isUnauthorized());
    http.perform(
            org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(
                "/api/v1/auth/logout"))
        .andExpect(
            org.springframework.test.web.servlet.result.MockMvcResultMatchers.status()
                .isForbidden());
  }

  @Test
  void registrationRotationAndVerification() {
    var profile =
        new IdentityService.Profile(
            "Synthetic Example",
            null,
            null,
            null,
            "General Medicine",
            "TEST-101",
            3,
            "Example Institute",
            "Population health");
    for (String role : List.of("PATIENT", "DOCTOR", "RESEARCHER")) {
      var email = role.toLowerCase(Locale.ROOT) + "@example.test";
      service.register(role, email, "Synthetic phrase 2030", profile);
      var session = service.login(email, "Synthetic phrase 2030");
      var rotated = service.rotate(session.refreshToken());
      assertThrows(
          org.springframework.web.server.ResponseStatusException.class,
          () -> service.rotate(session.refreshToken()));
      UUID id = UUID.fromString(tokens.decode(rotated.accessToken(), "access").getSubject());
      assertEquals(role, service.me(id).get("role"));
      service.logout(rotated.refreshToken());
      assertThrows(
          org.springframework.web.server.ResponseStatusException.class,
          () -> service.rotate(rotated.refreshToken()));
    }
    assertEquals(2, service.list(true, 0, 10, "").size());
    assertEquals("researcher@example.test", service.list(true, 0, 1, "RESEARCHER@EXAMPLE").getFirst().get("email"));
    assertTrue(service.list(true, 0, 10, "patient@example.test").isEmpty());
    assertTrue(service.list(false, 0, 10, "%").isEmpty());
    var admin = service.create("operator@example.test", "Synthetic operator phrase", "ADMIN");
    for (var row : service.list(true, 0, 10, ""))
      service.moderate(
          admin.id,
          row.get("role").toString().toLowerCase(Locale.ROOT) + "s",
          (UUID) row.get("id"),
          "APPROVED");
    assertTrue(service.list(true, 0, 10, "").isEmpty());
  }
}
