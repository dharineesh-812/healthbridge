package com.healthbridge.insurance;

import static com.healthbridge.insurance.InsuranceModels.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.*;
import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.*;
import jakarta.servlet.http.Cookie;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.*;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;

@SpringBootTest(properties={"HEALTHBRIDGE_JWT_SECRET=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
    "HEALTHBRIDGE_ADMIN_EMAIL=", "HEALTHBRIDGE_ADMIN_PASSWORD=", "HEALTHBRIDGE_INSURANCE_DEMO_PASSWORD=",
    "healthbridge.appointments.scheduling-enabled=false", "HEALTHBRIDGE_INSURANCE_SEED_OUTSIDE_HOSPITAL=true"})
@ActiveProfiles("dev")
@AutoConfigureMockMvc
@Testcontainers
class InsuranceIntegrationTest {
  @Container static PostgreSQLContainer<?> pg = new PostgreSQLContainer<>("postgres:17");
  private static final String ROOT = "/api/v1/insurance";
  private static final UUID AFFILIATION = UUID.fromString("00110000-0000-4000-8000-000000000003");
  private static final UUID HOSPITAL = UUID.fromString("00110000-0000-4000-8000-000000000002");
  private static final UUID OUTSIDE = UUID.fromString("00110000-0000-4000-8000-000000000014");

  @DynamicPropertySource
  static void datasource(DynamicPropertyRegistry r) {
    r.add("spring.datasource.url",pg::getJdbcUrl);
    r.add("spring.datasource.username",pg::getUsername);
    r.add("spring.datasource.password",pg::getPassword);
  }

  @Autowired MockMvc http;
  @Autowired ObjectMapper json;
  @Autowired JdbcTemplate db;

  @Test void policiesAreMaskedOwnedUniqueAndSupportPrimaryAndDeactivation() throws Exception {
    var patient = user("PATIENT");
    var other = user("PATIENT");
    var body = policy("CARESHIELD","ESSENTIAL","CS-OK-TEST0001",true);
    var first = perform(post(ROOT+"/policies"),patient,body,201);
    assertEquals("•••• 0001",first.path("maskedPolicyNumber").asText());
    assertFalse(first.toString().contains("CS-OK-TEST0001"));
    assertEquals("UNKNOWN",first.path("policyVerificationStatus").asText());
    perform(post(ROOT+"/policies"),patient,body,409);
    var id = first.path("id").asText();
    perform(get(ROOT+"/policies/"+id),other,null,404);
    perform(get(ROOT+"/policies/me"),user("DOCTOR"),null,403);
    var second = perform(post(ROOT+"/policies"),patient,policy("MEDISECURE","STANDARD","MS-OK-TEST0002",true),201);
    assertFalse(perform(get(ROOT+"/policies/"+id),patient,null,200).path("primaryPolicy").asBoolean());
    perform(patch(ROOT+"/policies/"+id+"/primary"),patient,null,200);
    assertFalse(perform(get(ROOT+"/policies/"+second.path("id").asText()),patient,null,200).path("primaryPolicy").asBoolean());
    var inactive = perform(patch(ROOT+"/policies/"+id+"/deactivate"),patient,null,200);
    assertEquals("INACTIVE",inactive.path("policyStatus").asText());
    assertFalse(inactive.path("primaryPolicy").asBoolean());
    perform(post(ROOT+"/policies"),patient,policy("CARESHIELD","ESSENTIAL","MS-OK-TEST0003",false),400);
  }

  @Test void comparesProvidersAndPersistsFailuresWithoutFabricatingCoverage() throws Exception {
    var patient = user("PATIENT");
    assertTrue(verify(patient,new CheckInput(AFFILIATION,null,Mode.IN_PERSON,false)).path("noPolicy").asBoolean());
    var care = register(patient,"CARESHIELD","ESSENTIAL","CS-OK-COMP0001");
    var medi = register(patient,"MEDISECURE","STANDARD","MS-OK-COMP0002");
    var timeout = register(patient,"HEALTHGUARD","PREAUTH","HG-TIMEOUT-COMP0003");
    var malformed = register(patient,"HEALTHGUARD","PREAUTH","HG-MALFORMED-COMP0004");
    var expired = register(patient,"CARESHIELD","ESSENTIAL","CS-EXPIRED-COMP0005");
    var invalid = register(patient,"MEDISECURE","STANDARD","MS-INVALID-COMP0006");
    var input = new CheckInput(AFFILIATION,null,Mode.IN_PERSON,false);
    var response = verify(patient,input);
    var good = result(response,care);
    assertEquals("PARTIALLY_COVERED",good.path("eligibilityStatus").asText());
    assertEquals(500,good.path("consultationFee").asInt());
    assertEquals(400,good.path("estimatedCoveredAmount").asInt());
    assertEquals(288,result(response,medi).path("estimatedCoveredAmount").asInt());
    assertEquals(good.path("id"),response.path("recommendedCheckId"));
    assertEquals("UNKNOWN",result(response,timeout).path("eligibilityStatus").asText());
    assertEquals("PROVIDER_TIMEOUT",result(response,timeout).path("failureCode").asText());
    assertTrue(result(response,timeout).path("estimatedPatientAmount").isNull());
    assertEquals("MALFORMED_RESPONSE",result(response,malformed).path("failureCode").asText());
    assertEquals("EXPIRED",result(response,expired).path("policyVerificationStatus").asText());
    assertEquals("INVALID",result(response,invalid).path("policyVerificationStatus").asText());
    assertEquals(good.path("id"),result(verify(patient,input),care).path("id"));
    perform(get(ROOT+"/eligibility/"+good.path("id").asText()),user("PATIENT"),null,404);
    var history = perform(get(ROOT+"/eligibility/me").param("size","2"),patient,null,200);
    assertEquals(2,history.path("items").size());
    assertTrue(history.path("hasNext").asBoolean());
    var filtered = perform(get(ROOT+"/eligibility/me").param("search","careshield"),patient,null,200);
    assertFalse(filtered.path("items").isEmpty());
    for (var item : filtered.path("items")) assertEquals("CareShield Insurance",item.path("providerName").asText());
    var noMatches = perform(get(ROOT+"/eligibility/me").param("search","not-a-provider"),patient,null,200);
    assertTrue(noMatches.path("items").isEmpty());
  }

  @Test void hospitalChecksAndServiceExclusionsKeepIndependentStatuses() throws Exception {
    var patient = user("PATIENT");
    var care = register(patient,"CARESHIELD","ESSENTIAL","CS-OK-NETW0001");
    var plus = register(patient,"CARESHIELD","PLUS","CS-OK-NETW0002");
    var economy = register(patient,"MEDISECURE","ECONOMY","MS-OK-NETW0003");
    var outside = verify(patient,new CheckInput(null,OUTSIDE,null,false));
    assertEquals("OUT_OF_NETWORK",result(outside,care).path("networkStatus").asText());
    assertEquals("IN_NETWORK",result(outside,plus).path("networkStatus").asText());
    assertTrue(result(outside,plus).path("consultationFee").isNull());
    assertTrue(result(outside,plus).path("estimatedCoveredAmount").isNull());
    var check = result(verify(patient,new CheckInput(AFFILIATION,null,Mode.VIDEO,false)),economy);
    assertEquals("IN_NETWORK",check.path("networkStatus").asText());
    assertEquals("INELIGIBLE",check.path("eligibilityStatus").asText());
    assertEquals(0,check.path("estimatedCoveredAmount").asInt());
  }

  @Test void appointmentUsesOwnedCurrentEstimateAtomicallyAndSelfPayStillWorks() throws Exception {
    var patient = user("PATIENT");
    var id = register(patient,"CARESHIELD","PLUS","CS-OK-BOOK0001");
    var slot = availableSlot();
    var input = new CheckInput(AFFILIATION,null,Mode.IN_PERSON,false);
    var stale = result(verify(patient,input),id);
    db.update("UPDATE insurance_eligibility_checks SET checked_at=now()-interval '2 minutes',expires_at=now()-interval '1 minute' WHERE id=?",
        UUID.fromString(stale.path("id").asText()));
    perform(post("/api/v1/appointments").header("Idempotency-Key","expired"),patient,booking(slot,id,stale),409);
    var current = result(verify(patient,input),id);
    assertNotEquals(stale.path("id"),current.path("id"));
    perform(post("/api/v1/appointments").header("Idempotency-Key","other"),user("PATIENT"),booking(slot,id,current),409);
    var appointment = perform(post("/api/v1/appointments").header("Idempotency-Key","insured"),patient,booking(slot,id,current),201);
    var replay = perform(post("/api/v1/appointments").header("Idempotency-Key","insured"),patient,booking(slot,id,current),201);
    assertEquals(appointment.path("id"),replay.path("id"));
    perform(post("/api/v1/appointments").header("Idempotency-Key","insured"),patient,
        Map.of("slotId",slot,"mode","IN_PERSON"),409);
    var appointmentId = appointment.path("id").asText();
    var detailsPath = "/api/v1/appointments/"+appointmentId+"/insurance";
    var detail = perform(get(detailsPath),patient,null,200);
    assertEquals("INSURANCE",detail.path("paymentPreference").asText());
    assertEquals(500,detail.path("estimatedCoveredAmount").asInt());
    assertEquals(appointment.path("id"),perform(get(ROOT+"/eligibility/"+current.path("id").asText()),patient,null,200).path("appointmentId"));
    perform(get(detailsPath),user("PATIENT"),null,404);
    var self = perform(post("/api/v1/appointments").header("Idempotency-Key","self"),patient,
        Map.of("slotId",availableSlot(),"mode","IN_PERSON"),201);
    assertEquals("SELF_PAY",perform(get("/api/v1/appointments/"+self.path("id").asText()+"/insurance"),patient,null,200)
        .path("paymentPreference").asText());
    db.update("UPDATE doctor_hospital_affiliations SET fee=600 WHERE id=?",AFFILIATION);
    try {
      perform(post("/api/v1/appointments/"+appointmentId+"/reschedule"),patient,Map.of("slotId",availableSlot()),200);
      var historical = perform(get(detailsPath),patient,null,200);
      assertTrue(historical.path("invalidated").asBoolean());
      assertEquals(600,historical.path("consultationFee").asInt());
      assertEquals(500,historical.path("estimatedCoveredAmount").asInt());
      perform(post("/api/v1/appointments/"+appointmentId+"/cancel"),patient,Map.of("reason","Synthetic cancellation"),200);
      assertEquals(appointment.path("id"),
          perform(get(ROOT+"/eligibility/"+current.path("id").asText()),patient,null,200).path("appointmentId"));
    } finally {
      db.update("UPDATE doctor_hospital_affiliations SET fee=500 WHERE id=?",AFFILIATION);
    }
  }

  @Test void preauthorizationIsOwnedAndIdempotentAndResolvesAllOutcomes() throws Exception {
    var patient = user("PATIENT");
    var expected = Map.of("PREAUTH","APPROVED","REVIEW","REJECTED","EXPIRY","EXPIRED");
    for (var plan : expected.keySet()) {
      var id = register(patient,"HEALTHGUARD",plan,"HG-OK-"+plan+"12345678");
      var input = new CheckInput(AFFILIATION,null,Mode.IN_PERSON,false);
      var check = result(verify(patient,input),id);
      assertEquals("PRE_AUTH_REQUIRED",check.path("eligibilityStatus").asText());
      var request = new AuthorizationInput(UUID.fromString(check.path("id").asText()));
      var url = ROOT+"/preauthorizations";
      var created = perform(post(url).header("Idempotency-Key",plan),patient,request,201);
      assertEquals("REQUESTED",created.path("status").asText());
      assertEquals(created.path("id"),perform(post(url).header("Idempotency-Key",plan),patient,request,201).path("id"));
      var detail = url+"/"+created.path("id").asText();
      perform(get(detail),user("PATIENT"),null,404);
      db.update("UPDATE insurance_preauthorization_requests SET requested_at=now()-interval '10 seconds' WHERE id=?",
          UUID.fromString(created.path("id").asText()));
      assertEquals(expected.get(plan),perform(get(detail),patient,null,200).path("status").asText());
      if (plan.equals("PREAUTH")) {
        var refreshed = result(verify(patient,new CheckInput(AFFILIATION,null,Mode.IN_PERSON,true)),id);
        assertEquals("APPROVED",refreshed.path("preauthorizationStatus").asText());
        var appointment = perform(post("/api/v1/appointments").header("Idempotency-Key","approved"),patient,
            booking(availableSlot(),id,refreshed),201);
        assertEquals(appointment.path("id"),perform(get(detail),patient,null,200).path("appointmentId"));
      }
    }
  }

  @Test void adminConfigurationChangesInvalidateQuotesAndStatisticsAreRoleProtected() throws Exception {
    var patient = user("PATIENT");
    var admin = user("ADMIN");
    var id = register(patient,"CARESHIELD","PLUS","CS-OK-ADMN0001");
    var input = new CheckInput(AFFILIATION,null,Mode.IN_PERSON,false);
    var quote = result(verify(patient,input),id);
    var api = "/api/v1/admin/insurance";
    perform(get(api+"/statistics"),patient,null,403);
    var stats = perform(get(api+"/statistics"),admin,null,200);
    assertEquals(3,stats.path("providers").size());
    var provider = bodyProvider("CARESHIELD");
    perform(put(api+"/providers/"+provider),admin,Map.of("code","CARESHIELD","name","CareShield Insurance",
        "description","Synthetic configuration test","active",true,"simulation","UNAVAILABLE"),200);
    try {
      var fresh = result(verify(patient,input),id);
      assertNotEquals(quote.path("id"),fresh.path("id"));
      assertEquals("PROVIDER_UNAVAILABLE",fresh.path("failureCode").asText());
      assertTrue(fresh.path("estimatedCoveredAmount").isNull());
    } finally {
      perform(put(api+"/providers/"+provider),admin,Map.of("code","CARESHIELD","name","CareShield Insurance",
          "description","Synthetic configuration test","active",true,"simulation","NORMAL"),200);
    }
  }

  private UUID availableSlot() throws Exception {
    perform(post("/api/v1/admin/appointment-slots/generate"),user("ADMIN"),null,200);
    return db.queryForObject("""
        SELECT id FROM appointment_slots WHERE affiliation_id=? AND status='AVAILABLE' AND starts_at>now()
        ORDER BY starts_at LIMIT 1
        """,UUID.class,AFFILIATION);
  }

  private Map<String,Object> booking(UUID slot,String policy,JsonNode check) {
    return Map.of("slotId",slot,"mode","IN_PERSON","policyId",policy,"eligibilityCheckId",check.path("id").asText());
  }

  private JsonNode verify(UUID patient,CheckInput body) throws Exception {
    return perform(post(ROOT+"/eligibility/check"),patient,body,200);
  }

  private JsonNode result(JsonNode comparison,String id) {
    for (var result : comparison.path("results")) if (id.equals(result.path("policyId").asText())) return result;
    throw new AssertionError("Missing comparison result for policy "+id);
  }

  private UUID bodyProvider(String code) {
    return db.queryForObject("SELECT id FROM insurance_providers WHERE provider_code=?",UUID.class,code);
  }

  private PolicyInput policy(String code,String plan,String number,boolean primary) {
    var provider = bodyProvider(code);
    var planId = db.queryForObject("SELECT id FROM insurance_plans WHERE provider_id=? AND plan_code=?",UUID.class,provider,plan);
    return new PolicyInput(provider,planId,number,"Synthetic Example",Relationship.SELF,
        LocalDate.of(2020,1,1),LocalDate.of(2099,12,31),primary);
  }

  private String register(UUID patient,String code,String plan,String number) throws Exception {
    return perform(post(ROOT+"/policies"),patient,policy(code,plan,number,false),201).path("id").asText();
  }

  private UUID user(String role) {
    var id = UUID.randomUUID();
    db.update("INSERT INTO users(id,email,password_hash,role,status) VALUES (?,?,'synthetic-test-hash',?,'ACTIVE')",
        id,id+"@example.test",role);
    if ("PATIENT".equals(role))
      db.update("INSERT INTO patient_profiles(user_id,full_name) VALUES (?,'Synthetic patient')",id);
    return id;
  }

  private JsonNode perform(MockHttpServletRequestBuilder request,UUID id,Object body,int expected) throws Exception {
    var claims = new JWTClaimsSet.Builder().issuer("healthbridge").subject(id.toString()).claim("purpose","access")
        .issueTime(new Date()).expirationTime(Date.from(Instant.now().plusSeconds(300))).build();
    var jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256),claims);
    jwt.sign(new MACSigner(new byte[32]));
    request.header("Authorization","Bearer "+jwt.serialize()).header("X-XSRF-TOKEN","test-csrf")
        .cookie(new Cookie("XSRF-TOKEN","test-csrf"));
    if (body!=null) request.contentType("application/json").content(json.writeValueAsString(body));
    var response = http.perform(request).andExpect(status().is(expected)).andReturn().getResponse();
    return json.readTree(response.getContentAsByteArray());
  }
}
