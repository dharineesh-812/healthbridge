package com.healthbridge.discovery;

import static org.junit.jupiter.api.Assertions.*;

import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.*;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;

@SpringBootTest(
    properties = {
      "HEALTHBRIDGE_JWT_SECRET=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
      "HEALTHBRIDGE_ADMIN_EMAIL=",
      "HEALTHBRIDGE_ADMIN_PASSWORD=",
      "healthbridge.appointments.scheduling-enabled=false"
    })
@ActiveProfiles("dev")
@Testcontainers
@Transactional
class DiscoveryIntegrationTest {
  @Container static PostgreSQLContainer<?> pg = new PostgreSQLContainer<>("postgres:17");

  @DynamicPropertySource
  static void datasource(DynamicPropertyRegistry r) {
    r.add("spring.datasource.url", pg::getJdbcUrl);
    r.add("spring.datasource.username", pg::getUsername);
    r.add("spring.datasource.password", pg::getPassword);
  }

  @Autowired DiscoveryService search;
  @Autowired ProviderManagement manage;
  @Autowired JdbcTemplate db;

  @Test
  void verifiedVisibilityAndEligibility() {
    var first = search.doctors(null, 0, 5, "name", null).get(0);
    UUID doctor = (UUID) first.get("doctor_id"), hospital = (UUID) first.get("hospital_id");
    db.update("update doctor_profiles set verification_status='PENDING' where user_id=?", doctor);
    assertTrue(search.doctors(null, 0, 5, "name", null).isEmpty());
    db.update("update doctor_profiles set verification_status='APPROVED' where user_id=?", doctor);
    manage.review("hospitals", hospital, "REJECTED");
    assertTrue(search.hospitals(null, null, null, 0, 5, "name", null).isEmpty());
    assertTrue(search.doctors(null, 0, 5, "name", null).isEmpty());
    manage.review("hospitals", hospital, "APPROVED");
    manage.review("affiliations", (UUID) first.get("affiliation_id"), "REJECTED");
    assertTrue(search.doctors(null, 0, 5, "name", null).isEmpty());
  }

  @Test
  void schedulesRespectLeaveAndRejectOverlap() {
    var card = search.doctors(null, 0, 5, "name", null).get(0);
    UUID doc = (UUID) card.get("doctor_id"), aff = (UUID) card.get("affiliation_id");
    var times =
        new ProviderManagement.Schedule(aff, 2, LocalTime.of(10, 0), LocalTime.of(12, 0), 20);
    UUID id = manage.schedule(doc, null, times);
    LocalDate day = LocalDate.of(2030, 1, 1);
    var filters =
        new DiscoveryService.Filters(null, null, null, null, null, null, null, null, null, day);
    assertEquals(1, search.doctors(filters, 0, 5, "name", null).size());
    manage.leave(doc, new ProviderManagement.Leave(id, day, day));
    assertTrue(search.doctors(filters, 0, 5, "name", null).isEmpty());
    assertThrows(
        org.springframework.web.server.ResponseStatusException.class,
        () -> manage.schedule(doc, null, times));
  }

  @Test
  void matchExplainsScoreAndHonorsRequiredFilters() {
    var pref = new DiscoveryService.Preferences("Chennai", null, null, null, null, null, null);
    var req = new DiscoveryService.Match("knee pain", null, pref);
    var response = search.match(req, 0, 5);
    assertEquals(Set.of("Orthopedics"), response.get("suggestedSpecialties"));
    var first = (DiscoveryService.Ranked) ((List<?>) response.get("results")).get(0);
    assertEquals(33.3, first.score());
    assertEquals(2, first.explanation().size());
    var filters =
        new DiscoveryService.Filters(
            null, "Different city", null, null, null, null, null, null, null, null);
    assertEquals(
        0, search.match(new DiscoveryService.Match(null, filters, pref), 0, 5).get("total"));
  }

  @Test
  void filtersApplyToOneAffiliationAndDoctorLeaveAppliesToThemAll() {
    var card = search.doctors(null, 0, 5, "name", null).getFirst();
    UUID doctor = (UUID) card.get("doctor_id");
    UUID hospital = manage.hospital(null, new ProviderManagement.Hospital("Other hospital", "Other city",
        "Synthetic address", "Europe/London", null, null, null, null, null, null));
    manage.review("hospitals", hospital, "APPROVED");
    UUID affiliation = manage.affiliate(doctor, null,
        new ProviderManagement.Affiliation(hospital, new java.math.BigDecimal("100"), "VIDEO", true));
    manage.review("affiliations", affiliation, "APPROVED");
    LocalDate day = LocalDate.of(2030, 1, 7);
    manage.schedule(doctor, null, new ProviderManagement.Schedule(affiliation, 1, LocalTime.of(13,0), LocalTime.of(15,0), 30));
    var incompatible = new DiscoveryService.Filters(null, "Chennai", null, null, null,
        new java.math.BigDecimal("150"), 5, "VIDEO", "Tamil", day);
    assertTrue(search.doctors(incompatible, 0, 5, "experience", doctor).isEmpty());
    var available = new DiscoveryService.Filters(null, null, null, null, null, null, null, null, null, day);
    assertEquals(2, search.doctors(available, 0, 5, "fee", doctor).size());
    UUID leave = manage.leave(doctor, new ProviderManagement.Leave(null, day, day));
    assertTrue(search.doctors(available, 0, 5, "fee", doctor).isEmpty());
    manage.remove(doctor, "schedule-exceptions", leave);
    assertEquals(2, search.doctors(available, 0, 5, "fee", doctor).size());
  }

  @Test
  void qualificationAndSpecialtyChangesRequireApprovalBeforePublication() {
    var card = search.doctors(null, 0, 5, "name", null).getFirst();
    UUID doctor = (UUID) card.get("doctor_id");
    List<UUID> specialties = db.queryForList("SELECT id FROM specializations WHERE name IN ('General Medicine','ENT') ORDER BY name DESC", UUID.class);
    manage.professional(doctor, new ProviderManagement.Professional("Synthetic biography", "Synthetic qualification",
        "English, Tamil", "Asia/Kolkata", specialties));
    assertTrue(search.doctors(null, 0, 5, "name", doctor).isEmpty());
    assertEquals("PENDING", db.queryForObject("SELECT verification_status FROM doctor_profiles WHERE user_id=?",String.class,doctor));
    db.update("UPDATE doctor_profiles SET verification_status='APPROVED' WHERE user_id=?",doctor);
    var published = search.doctors(null, 0, 5, "name", doctor).getFirst();
    assertEquals("Synthetic qualification",published.get("qualifications"));
    assertEquals("ENT, General Medicine",published.get("specialties"));
    assertEquals("Synthetic biography",published.get("bio"));
    UUID affiliation = (UUID) card.get("affiliation_id"), hospital = (UUID) card.get("hospital_id");
    manage.affiliate(doctor, affiliation, new ProviderManagement.Affiliation(hospital, new java.math.BigDecimal("500"), "BOTH", false));
    manage.review("affiliations", affiliation, "APPROVED");
    assertTrue(search.doctors(null, 0, 5, "name", doctor).isEmpty());
    manage.affiliate(doctor, affiliation, new ProviderManagement.Affiliation(hospital, new java.math.BigDecimal("500"), "BOTH", true));
    manage.review("affiliations", affiliation, "APPROVED");
    assertEquals(1, search.doctors(null, 0, 5, "name", doctor).size());
  }

  @Test
  @Transactional(propagation = Propagation.NOT_SUPPORTED)
  void concurrentScheduleChangesSerializeOnDoctor() throws Exception {
    var card = search.doctors(null, 0, 5, "name", null).getFirst();
    UUID doctor = (UUID) card.get("doctor_id"), affiliation = (UUID) card.get("affiliation_id");
    var window = new ProviderManagement.Schedule(affiliation, 7, LocalTime.of(10,0), LocalTime.of(12,0), 30);
    var ready = new CountDownLatch(2);
    var start = new CountDownLatch(1);
    Callable<Integer> create = () -> {
      ready.countDown();
      if (!start.await(10, TimeUnit.SECONDS)) throw new TimeoutException();
      try { manage.schedule(doctor, null, window); return 201; }
      catch (ResponseStatusException e) { return e.getStatusCode().value(); }
    };
    try (var pool = Executors.newFixedThreadPool(2)) {
      var first = pool.submit(create);
      var second = pool.submit(create);
      assertTrue(ready.await(10, TimeUnit.SECONDS));
      start.countDown();
      assertEquals(List.of(201,409), List.of(first.get(15,TimeUnit.SECONDS),second.get(15,TimeUnit.SECONDS)).stream().sorted().toList());
    }
  }
}
