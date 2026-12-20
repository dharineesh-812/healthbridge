package com.healthbridge.appointment;

import static com.healthbridge.appointment.AppointmentModels.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.*;
import jakarta.servlet.http.Cookie;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.IntFunction;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.*;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.*;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;

@SpringBootTest(properties = {"HEALTHBRIDGE_JWT_SECRET=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
    "HEALTHBRIDGE_ADMIN_EMAIL=", "HEALTHBRIDGE_ADMIN_PASSWORD=", "healthbridge.appointments.scheduling-enabled=false"})
@AutoConfigureMockMvc
@Testcontainers
class AppointmentIntegrationTest {
  @Container static PostgreSQLContainer<?> pg = new PostgreSQLContainer<>("postgres:17");
  private static final Instant MONDAY = Instant.parse("2030-01-07T08:00:00Z");

  @DynamicPropertySource
  static void datasource(DynamicPropertyRegistry r) {
    r.add("spring.datasource.url", pg::getJdbcUrl);
    r.add("spring.datasource.username", pg::getUsername);
    r.add("spring.datasource.password", pg::getPassword);
  }

  static class MutableClock extends Clock {
    final AtomicReference<Instant> value = new AtomicReference<>(MONDAY);
    @Override public Instant instant() { return value.get(); }
    @Override public ZoneId getZone() { return ZoneOffset.UTC; }
    @Override public Clock withZone(ZoneId zone) { return Clock.fixed(instant(),zone); }
    void at(Instant instant) { value.set(instant); }
  }

  @TestConfiguration
  static class ClockConfig {
    @Bean @Primary MutableClock testClock() { return new MutableClock(); }
  }

  @Autowired MutableClock clock;
  @Autowired AppointmentService engine;
  @Autowired AppointmentQueries queries;
  @Autowired SlotService generation;
  @Autowired JdbcTemplate db;
  @Autowired MockMvc http;
  @Autowired ObjectMapper json;

  record Practice(UUID doctor, UUID hospital, UUID affiliation, UUID schedule) {}

  @BeforeEach void resetClock() { clock.at(MONDAY); }

  UUID user(String role) {
    UUID id = UUID.randomUUID();
    db.update("INSERT INTO users(id,email,password_hash,role,status) VALUES (?,?,'synthetic-test-hash',?,'ACTIVE')",
        id,id + "@example.test",role);
    if (role.equals("PATIENT")) db.update("INSERT INTO patient_profiles(user_id,full_name) VALUES (?,'Synthetic patient')",id);
    return id;
  }

  Practice practice() {
    UUID doctor = user("DOCTOR"), hospital = UUID.randomUUID(), affiliation = UUID.randomUUID(), schedule = UUID.randomUUID();
    db.update("""
        INSERT INTO doctor_profiles(user_id,full_name,specialization,registration_number,experience_years,verification_status,schedule_zone)
        VALUES (?,'Synthetic doctor','General Medicine',?,7,'APPROVED','UTC')
        """, doctor,doctor.toString());
    db.update("INSERT INTO hospitals(id,name,city,address,zone,verification_status) VALUES (?,'Synthetic hospital','Test city','Test address','UTC','APPROVED')",hospital);
    db.update("INSERT INTO doctor_hospital_affiliations(id,doctor_id,hospital_id,fee,mode,verification_status) VALUES (?,?,?,450,'BOTH','APPROVED')",
        affiliation,doctor,hospital);
    db.update("INSERT INTO doctor_schedules(id,affiliation_id,weekday,start_time,end_time,duration_minutes) VALUES (?,?,1,'09:00','12:00',30)",schedule,affiliation);
    return new Practice(doctor,hospital,affiliation,schedule);
  }

  List<Slot> slots(Practice p) {
    return db.query("""
        SELECT * FROM appointment_slots WHERE affiliation_id=? AND starts_at::date=DATE '2030-01-07'
        ORDER BY starts_at,id
        """,AppointmentRepository::slot,p.affiliation());
  }

  Booking request(Slot slot) { return new Booking(slot.id(),Mode.IN_PERSON,null); }

  @Test void generatesOnceAndReconcilesLeaveWithoutInvalidatingBookings() {
    var p = practice();
    assertEquals(30,generation.generate(p.doctor()));
    var available = slots(p);
    assertEquals(6,available.size());
    assertEquals(0,generation.generate(p.doctor()));
    var appointment = engine.book(user("PATIENT"),"reserve",request(available.getFirst()));
    db.update("INSERT INTO doctor_schedule_exceptions(schedule_id,from_date,to_date) VALUES (?,DATE '2030-01-07',DATE '2030-01-07')",p.schedule());
    assertEquals(0,generation.generate(p.doctor()));
    assertEquals(SlotStatus.BOOKED,slots(p).getFirst().status());
    assertEquals(5,slots(p).stream().filter(s -> s.status() == SlotStatus.BLOCKED).count());
    assertEquals(Status.CONFIRMED,engine.detail(appointment.patientId(),AppointmentService.Role.PATIENT,appointment.id()).status());
    assertConflict(() -> engine.book(user("PATIENT"),"leave",request(available.get(1))));
    db.update("DELETE FROM doctor_schedule_exceptions WHERE schedule_id=?",p.schedule());
    assertEquals(5,generation.generate(p.doctor()));
    clock.at(MONDAY.plus(Duration.ofHours(3)));
    assertConflict(() -> engine.book(user("PATIENT"),"past",request(available.get(1))));
    assertTrue(generation.available(p.affiliation(),LocalDate.of(2030,1,7),0,100).slots()
        .stream().allMatch(s -> s.startsAt().toInstant().isAfter(clock.instant())));
  }

  @Test void bookingIsIdempotentAndRecordsNotificationsAndAuthorization() throws Exception {
    var p = practice();
    generation.generate(p.doctor());
    var slot = slots(p).getFirst();
    UUID owner = user("PATIENT"), other = user("PATIENT");
    var request = new Booking(slot.id(),Mode.VIDEO,"Synthetic visit reason");
    var booked = engine.book(owner,"key",request);
    assertEquals(booked,engine.book(owner,"key",request));
    assertConflict(() -> engine.book(owner,"key",new Booking(slot.id(),Mode.IN_PERSON,null)));
    assertConflict(() -> engine.book(other,"lost",request));
    assertEquals(0, count("SELECT count(*) FROM idempotency_records WHERE user_id=?",other));
    assertEquals(1,queries.unread(owner));
    assertEquals(1,queries.unread(p.doctor()));
    var notice = queries.notifications(owner,0,20).items().getFirst();
    assertFalse(notice.message().contains(request.reason()));
    queries.read(owner,notice.id());
    assertEquals(0,queries.unread(owner));
    http.perform(get("/api/v1/appointments/me")).andExpect(status().isUnauthorized());
    http.perform(get("/api/v1/appointments/{id}",booked.id()).header("Authorization",bearer(other))).andExpect(status().isNotFound());
    http.perform(get("/api/v1/appointments/{id}",booked.id()).header("Authorization",bearer(owner)))
        .andExpect(status().isOk()).andExpect(jsonPath("$.reference").value(booked.reference()));
    http.perform(get("/api/v1/admin/appointments").header("Authorization",bearer(owner))).andExpect(status().isForbidden());
    http.perform(get("/api/v1/appointments/me?page=-1").header("Authorization",bearer(owner))).andExpect(status().isBadRequest());
  }

  @Test void exactlyOneOfOneHundredHttpRequestsBooksTheSlot() throws Exception {
    var p = practice();
    generation.generate(p.doctor());
    var slot = slots(p).getFirst();
    var tokens = new ArrayList<String>();
    for (int i = 0; i < 100; i++) tokens.add(bearer(user("PATIENT")));
    long started = System.nanoTime();
    var results = concurrent(100, i -> () -> bookOverHttp(tokens.get(i), "race-" + i, slot));
    double elapsedSeconds = (System.nanoTime() - started) / 1_000_000_000.0;
    long booked = results.stream().filter(r -> r.code() == 201).count();
    long conflicts = results.stream().filter(r -> r.code() == 409 && r.body().contains("no longer available")).count();
    long active = count("SELECT count(*) FROM appointments WHERE slot_id=? AND status IN ('CONFIRMED','CHECKED_IN')",slot.id());
    assertEquals(1,booked, () -> results.stream().filter(r -> r.code() != 409).toList().toString());
    assertEquals(99,conflicts);
    assertEquals(1,active);
    assertEquals(1,count("SELECT count(*) FROM appointments WHERE slot_id=?",slot.id()));
    assertEquals(1,count("SELECT count(*) FROM idempotency_records i JOIN appointments a ON i.appointment_id=a.id WHERE a.slot_id=?",slot.id()));
    assertEquals(SlotStatus.BOOKED,slots(p).getFirst().status());
    System.out.printf("Booking race: requests=%d successful=%d slotConflicts=%d activeAppointments=%d finalSlot=BOOKED%n",
        results.size(),booked,conflicts,active);
    var durations = results.stream().mapToDouble(Reply::milliseconds).sorted().toArray();
    System.out.printf(java.util.Locale.ROOT,
        "Booking race timing: meanMs=%.2f medianMs=%.2f p95Ms=%.2f p99Ms=%.2f requestsPerSecond=%.2f unexpectedErrors=%d%n",
        java.util.Arrays.stream(durations).average().orElseThrow(),durations[49],durations[94],durations[98],
        durations.length/elapsedSeconds,results.size()-booked-conflicts);
  }

  @Test void concurrentIdenticalRequestsReturnOriginalResponse() throws Exception {
    var p = practice();
    generation.generate(p.doctor());
    var slot = slots(p).getFirst();
    var token = bearer(user("PATIENT"));
    var results = concurrent(12, i -> () -> bookOverHttp(token,"identical",slot));
    assertTrue(results.stream().allMatch(r -> r.code() == 201));
    var original = json.readTree(results.getFirst().body());
    for (var result : results) assertEquals(original,json.readTree(result.body()));
    assertEquals(1,count("SELECT count(*) FROM appointments WHERE slot_id=?",slot.id()));
    System.out.printf("Idempotency race: requests=%d identicalSuccessfulResponses=%d appointments=1%n",results.size(),results.size());
  }

  @Test void concurrentDifferentDoctorsCannotCreateOverlappingPatientAppointments() throws Exception {
    var first = practice(); var second = practice();
    generation.generate(first.doctor()); generation.generate(second.doctor());
    var overlapping = List.of(slots(first).getFirst(),slots(second).getFirst());
    UUID patient = user("PATIENT");
    var outcomes = concurrent(2,i -> () -> resultStatus(() -> engine.book(patient,"other-doctor-" + i,request(overlapping.get(i)))));
    assertEquals(List.of(201,409),outcomes.stream().sorted().toList());
    assertEquals(1,count("SELECT count(*) FROM appointments WHERE patient_id=?",patient));
  }

  @Test void reschedulingRollsBackAndOnlyOneConcurrentMoveWins() throws Exception {
    var p = practice(); generation.generate(p.doctor());
    var free = slots(p);
    var first = engine.book(user("PATIENT"),"first",request(free.get(0)));
    var second = engine.book(user("PATIENT"),"second",request(free.get(1)));
    assertConflict(() -> engine.reschedule(first.patientId(),first.id(),new Reschedule(second.slotId())));
    assertEquals(first,engine.detail(first.patientId(),AppointmentService.Role.PATIENT,first.id()));
    assertEquals(1,count("SELECT count(*) FROM appointment_status_history WHERE appointment_id=?",first.id()));
    db.update("UPDATE doctor_hospital_affiliations SET fee=550 WHERE id=?",p.affiliation());
    var originals = List.of(first,second);
    var results = concurrent(2,i -> () -> resultStatus(() -> engine.reschedule(originals.get(i).patientId(),originals.get(i).id(),new Reschedule(free.get(2).id()))));
    assertEquals(List.of(201,409),results.stream().sorted().toList());
    for (int i = 0; i < 2; i++) {
      var previous = originals.get(i);
      var current = engine.detail(previous.patientId(),AppointmentService.Role.PATIENT,previous.id());
      if (results.get(i) == 201) {
        assertEquals(free.get(2).id(),current.slotId());
        assertEquals("550.00",current.fee().toPlainString());
        assertEquals(SlotStatus.AVAILABLE,generation.find(previous.slotId()).status());
      } else assertEquals(previous,current);
    }
  }

  @Test void cancellationOffersFifoAndExpirationRacesWithAcceptance() throws Exception {
    var p = practice(); generation.generate(p.doctor());
    var slot = slots(p).getFirst();
    var booked = engine.book(user("PATIENT"),"occupy",request(slot));
    var first = engine.join(user("PATIENT"),slot.id());
    clock.at(MONDAY.plusSeconds(1));
    var second = engine.join(user("PATIENT"),slot.id());
    assertEquals(second.id(),engine.join(second.patientId(),slot.id()).id());
    var cancelled = engine.cancel(booked.patientId(),AppointmentService.Role.PATIENT,booked.id(),new Cancellation("Synthetic cancellation"));
    assertEquals(Status.CANCELLED,cancelled.status());
    assertEquals(cancelled,engine.cancel(booked.patientId(),AppointmentService.Role.PATIENT,booked.id(),new Cancellation("Retry")));
    assertEquals(2,count("SELECT count(*) FROM appointment_status_history WHERE appointment_id=?",booked.id()));
    var offer = queries.waiting(first.patientId(),0,20).items().getFirst();
    assertEquals(QueueStatus.OFFERED,offer.status());
    assertEquals(QueueStatus.WAITING,queries.waiting(second.patientId(),0,20).items().getFirst().status());
    assertEquals(404,resultStatus(() -> engine.accept(second.patientId(),first.id(),"wrong-owner",new Offer(Mode.VIDEO,null))));
    clock.at(offer.offerExpiresAt().toInstant());
    var outcomes = concurrent(2,i -> i == 0
        ? () -> resultStatus(() -> engine.accept(first.patientId(),first.id(),"too-late",new Offer(Mode.VIDEO,null)))
        : () -> { engine.expire(slot.id()); return 200; });
    assertEquals(List.of(409,200),outcomes);
    assertEquals(QueueStatus.EXPIRED,queries.waiting(first.patientId(),0,20).items().getFirst().status());
    assertEquals(2,queries.unread(first.patientId()));
    assertEquals(QueueStatus.OFFERED,queries.waiting(second.patientId(),0,20).items().getFirst().status());
    var accepted = engine.accept(second.patientId(),second.id(),"accept",new Offer(Mode.VIDEO,null));
    assertEquals(accepted,engine.accept(second.patientId(),second.id(),"accept",new Offer(Mode.VIDEO,null)));
    assertEquals(QueueStatus.ACCEPTED,queries.waiting(second.patientId(),0,20).items().getFirst().status());
    assertEquals(1,count("SELECT count(*) FROM appointments WHERE slot_id=? AND status='CONFIRMED'",slot.id()));
  }

  @Test void enforcesTransitionsAndBlocksReleasedSlotsForDeactivatedProviders() {
    var p = practice(); generation.generate(p.doctor());
    var first = engine.book(user("PATIENT"),"check-in",request(slots(p).get(0)));
    var second = engine.book(user("PATIENT"),"cancel",request(slots(p).get(1)));
    assertConflict(() -> engine.transition(p.doctor(),first.id(),Status.CHECKED_IN));
    assertConflict(() -> engine.transition(p.doctor(),first.id(),Status.COMPLETED));
    assertEquals(404,resultStatus(() -> engine.transition(user("DOCTOR"),first.id(),Status.NO_SHOW)));
    clock.at(first.startsAt().toInstant());
    assertEquals(Status.CHECKED_IN,engine.transition(p.doctor(),first.id(),Status.CHECKED_IN).status());
    assertEquals(Status.COMPLETED,engine.transition(p.doctor(),first.id(),Status.COMPLETED).status());
    db.update("UPDATE hospitals SET active=false WHERE id=?",p.hospital());
    engine.cancel(p.doctor(),AppointmentService.Role.DOCTOR,second.id(),new Cancellation("Facility unavailable"));
    assertEquals(SlotStatus.BLOCKED,generation.find(second.slotId()).status());
  }

  private int count(String sql, UUID id) { return db.queryForObject(sql,Integer.class,id); }

  private static void assertConflict(Runnable request) {
    assertEquals(409,assertThrows(ResponseStatusException.class,request::run).getStatusCode().value());
  }

  private static int resultStatus(Runnable request) {
    try { request.run(); return 201; }
    catch (ResponseStatusException error) { return error.getStatusCode().value(); }
  }

  record Reply(int code, String body, double milliseconds) {}

  private Reply bookOverHttp(String auth, String key, Slot slot) throws Exception {
    long started = System.nanoTime();
    var response = http.perform(post("/api/v1/appointments").header("Authorization", auth)
        .header("Idempotency-Key",key).header("X-XSRF-TOKEN","test-csrf").cookie(new Cookie("XSRF-TOKEN","test-csrf"))
        .contentType("application/json").content(json.writeValueAsString(request(slot)))).andReturn().getResponse();
    return new Reply(response.getStatus(),response.getContentAsString(),(System.nanoTime()-started)/1_000_000.0);
  }

  private static String bearer(UUID id) throws JOSEException {
    var claims = new JWTClaimsSet.Builder().issuer("healthbridge").subject(id.toString()).claim("purpose","access")
        .issueTime(new Date()).expirationTime(Date.from(Instant.now().plusSeconds(300))).build();
    var jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256),claims);
    jwt.sign(new MACSigner(new byte[32]));
    return "Bearer " + jwt.serialize();
  }

  private static <T> List<T> concurrent(int count, IntFunction<Callable<T>> operation) throws Exception {
    var ready = new CountDownLatch(count);
    var start = new CountDownLatch(1);
    try (ExecutorService workers = Executors.newFixedThreadPool(count)) {
      var results = new ArrayList<Future<T>>();
      for (int i = 0; i < count; i++) {
        var task = operation.apply(i);
        results.add(workers.submit(() -> {
          ready.countDown();
          if (!start.await(15,TimeUnit.SECONDS)) throw new TimeoutException("Start latch timed out");
          return task.call();
        }));
      }
      assertTrue(ready.await(15,TimeUnit.SECONDS));
      start.countDown();
      var completed = new ArrayList<T>();
      for (var result : results) completed.add(result.get(30,TimeUnit.SECONDS));
      return completed;
    }
  }
}
