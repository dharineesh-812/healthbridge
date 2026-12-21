
package com.healthbridge.research;

import static com.healthbridge.research.ResearchModels.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.healthbridge.storage.ObjectStorageService;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import jakarta.servlet.http.Cookie;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.*;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

@SpringBootTest(properties={"HEALTHBRIDGE_JWT_SECRET=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
    "HEALTHBRIDGE_ADMIN_EMAIL=", "HEALTHBRIDGE_ADMIN_PASSWORD=", "healthbridge.appointments.scheduling-enabled=false",
    "healthbridge.research.jobs-enabled=true", "healthbridge.research.worker-delay-ms=3600000",
    "healthbridge.research.cleanup-delay-ms=3600000", "HEALTHBRIDGE_RESEARCH_DEV_SEED=false"})
@AutoConfigureMockMvc
@Testcontainers
class ResearchIntegrationTest {
  private static final String ROOT = "/api/v1/research";
  private static final String ADMIN = "/api/v1/admin/research";
  private static final String ACCESS = "research-test-user";
  private static final String SECRET = "research-test-secret-" + UUID.randomUUID();
  private static final String BUCKET = "private-research-tests";
  private static final Set<Category> AGE = Set.of(Category.AGE_GROUP);
  private static final Set<Category> BOTH = Set.of(Category.AGE_GROUP,Category.REGION);
  @Container static final PostgreSQLContainer<?> pg = new PostgreSQLContainer<>("postgres:17");
  @Container static final GenericContainer<?> minio = new GenericContainer<>(DockerImageName.parse("healthbridge-storage:2026-12-16"))
      .withEnv("MINIO_ROOT_USER",ACCESS).withEnv("MINIO_ROOT_PASSWORD",SECRET).withCommand("server","/data")
      .withExposedPorts(9000).waitingFor(Wait.forHttp("/minio/health/ready"));

  @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url",pg::getJdbcUrl);
    registry.add("spring.datasource.username",pg::getUsername);
    registry.add("spring.datasource.password",pg::getPassword);
    registry.add("MINIO_ENDPOINT",ResearchIntegrationTest::endpoint);
    registry.add("MINIO_ACCESS_KEY",() -> ACCESS);
    registry.add("MINIO_SECRET_KEY",() -> SECRET);
    registry.add("MINIO_MEDICAL_RECORDS_BUCKET",() -> BUCKET);
  }

  @BeforeAll static void bucket() throws Exception {
    try (var client = MinioClient.builder().endpoint(endpoint()).credentials(ACCESS,SECRET).build()) {
      client.makeBucket(MakeBucketArgs.builder().bucket(BUCKET).build());
    }
  }

  private static String endpoint() { return "http://" + minio.getHost() + ":" + minio.getMappedPort(9000); }

  @Autowired JdbcTemplate db;
  @Autowired MockMvc http;
  @Autowired ObjectMapper json;
  @Autowired ResearchDatasetWorker worker;
  @Autowired ResearchDatasets datasets;
  @Autowired ResearchConsent consents;
  @Autowired ResearchCohort cohortReader;
  @Autowired ResearchAuthorizationService researchAccess;
  @MockitoSpyBean ObjectStorageService storage;

  @Test void versionedReviewConsentPrivacyAndRevocationUseTheRealHttpAndStorageBoundaries() throws Exception {
    UUID investigator = user("RESEARCHER",true);
    UUID pending = user("RESEARCHER",false);
    UUID outsider = user("RESEARCHER",true);
    UUID administrator = user("ADMIN",false);
    List<UUID> patients = cohort(15,24,Region.NORTH);
    UUID unmarked = user("PATIENT",false);
    call(get(ROOT+"/projects/me"),pending,null,403);
    call(post(ROOT+"/projects"),investigator,proposal(new Criteria(40,23,null),BOTH),400);
    UUID project = create(investigator,BOTH);
    call(get(ROOT+"/projects/"+project),outsider,null,404);
    assertEquals(project,id(payload(call(get(ADMIN+"/projects").param("search","SYNTHETIC STUDY").param("status","DRAFT")
        .param("size","1"),administrator,null,200)).get("items").get(0)));
    assertTrue(payload(call(get(ROOT+"/projects/me").param("search","Synthetic study"),outsider,null,200)).get("items").isEmpty());
    call(post(ROOT+"/projects/"+project+"/datasets/generate"),investigator,null,403);
    call(post(ROOT+"/projects/"+project+"/submit"),investigator,new VersionAction(1),200);
    call(post(ADMIN+"/projects/"+project+"/approve"),investigator,new ReviewInput(1,"Self review",BOTH,true),403);
    call(post(ADMIN+"/projects/"+project+"/approve"),administrator,new ReviewInput(1,"Out-of-scope review",
        Set.of(Category.CONSULTATION_QUARTER),true),400);
    call(post(ADMIN+"/projects/"+project+"/approve"),administrator,new ReviewInput(1,"Educator approval",BOTH,true),200);
    String preview = call(post(ROOT+"/projects/"+project+"/cohort/preview"),investigator,null,200).getResponse().getContentAsString();
    for (UUID patient : patients) assertFalse(preview.contains(patient.toString()));
    consents.recruit(investigator,project);
    consents.recruit(investigator,project);
    assertEquals(0,db.queryForObject("SELECT count(*) FROM research_consent_requests WHERE project_id=? AND patient_id=?",Integer.class,project,unmarked));

    UUID firstRequest = invitation(project,patients.getFirst());
    call(post(ROOT+"/consent-requests/"+firstRequest+"/grant"),patients.get(1),new Grant(true,AGE,true),404);
    call(post(ROOT+"/consent-requests/"+firstRequest+"/grant"),patients.getFirst(),new Grant(false,AGE,true),400);
    JsonNode receipt = payload(call(post(ROOT+"/consent-requests/"+firstRequest+"/grant"),patients.getFirst(),
        new Grant(true,AGE,true),200));
    UUID withdrawn = UUID.fromString(receipt.get("id").asText());
    for (int i=1;i<13;i++) consents.decide(patients.get(i),invitation(project,patients.get(i)),new Grant(true,AGE,true));
    consents.decide(patients.get(13),invitation(project,patients.get(13)),null);
    UUID expired = consents.decide(patients.get(14),invitation(project,patients.get(14)),new Grant(true,BOTH,true)).id();
    db.update("UPDATE research_consents SET expires_at=now()-interval '1 minute' WHERE id=?",expired);

    UUID requestDataset = id(payload(call(post(ROOT+"/projects/"+project+"/datasets/generate"),investigator,new DatasetInput(BOTH),202)).get("dataset"));
    assertEquals(requestDataset,datasets.generate(investigator,project,BOTH).dataset().id());
    worker.process(requestDataset);
    assertEquals("AVAILABLE",datasets.get(requestDataset).status());
    assertEquals(requestDataset,id(payload(call(get(ROOT+"/projects/"+project+"/datasets"),investigator,null,200))
        .get("items").get(0)));
    call(get(ADMIN+"/projects/"+project+"/datasets"),administrator,null,200);
    assertEquals(13,db.queryForObject("SELECT count(*) FROM research_dataset_members WHERE dataset_id=?",Integer.class,requestDataset));
    assertTrue(storage.objectExists(ResearchDatasets.key(requestDataset)));
    var anonymous = (HttpURLConnection) URI.create(endpoint()+"/"+BUCKET+"/"+ResearchDatasets.key(requestDataset)).toURL().openConnection();
    assertEquals(403,anonymous.getResponseCode());
    anonymous.disconnect();

    String analytics = call(get(ROOT+"/datasets/"+requestDataset+"/analytics"),investigator,null,200).getResponse().getContentAsString();
    assertTrue(analytics.contains("18–29"));
    assertTrue(analytics.contains("\"suppressed\":true"));
    assertFalse(analytics.contains("NORTH"));
    assertFalse(analytics.contains("object_key"));
    assertFalse(analytics.contains(patients.getFirst().toString()));
    call(get(ROOT+"/datasets/"+requestDataset+"/analytics").param("category","CONSULTATION_QUARTER"),investigator,null,403);
    call(get(ROOT+"/datasets/"+requestDataset+"/analytics"),outsider,null,404);
    UUID category = db.queryForObject("SELECT id FROM medical_record_categories WHERE category_code='LAB_REPORT'",UUID.class);
    UUID medicalRecord = id(payload(call(post("/api/v1/medical-records"),patients.getFirst(),
        Map.of("categoryId",category,"title","Synthetic research denial fixture","recordDate",LocalDate.now()),201)).get("record"));
    Project scope = researchAccess.project(project,false);
    var participants = List.of(new Candidate(patients.getFirst(),24,Region.NORTH),new Candidate(patients.get(1),24,Region.NORTH));
    assertEquals(List.of("LAB_REPORT","Unknown"),cohortReader.values(Category.RECORD_CATEGORY,participants,scope));
    assertEquals(List.of("Unknown","Unknown"),cohortReader.values(Category.CONSULTATION_QUARTER,participants,scope));
    call(get("/api/v1/medical-records/"+medicalRecord),investigator,null,404);
    call(get("/api/v1/medical-records/"+medicalRecord+"/documents/"+UUID.randomUUID()+"/download"),investigator,null,404);
    call(post(ROOT+"/projects/"+project+"/datasets/generate"),investigator,new DatasetInput(AGE),403);
    UUID ticket = id(payload(call(post(ROOT+"/datasets/"+requestDataset+"/exports"),investigator,null,201)));
    var download = call(get(ROOT+"/exports/"+ticket+"/download"),investigator,null,200).getResponse();
    assertTrue(download.getHeader("Cache-Control").contains("no-store"));
    assertTrue(download.getContentAsString(StandardCharsets.UTF_8).contains("Synthetic educational research data"));
    call(get(ROOT+"/exports/"+ticket+"/download"),investigator,null,403);
    UUID unused = id(payload(call(post(ROOT+"/datasets/"+requestDataset+"/exports"),investigator,null,201)));
    CountDownLatch opened = new CountDownLatch(1);
    CountDownLatch continueDownload = new CountDownLatch(1);
    doAnswer(invocation -> {
      opened.countDown();
      if (!continueDownload.await(12,TimeUnit.SECONDS)) throw new IllegalStateException("Test download gate timed out");
      return invocation.callRealMethod();
    }).when(storage).downloadObject(ResearchDatasets.key(requestDataset));
    try (var threads = Executors.newSingleThreadExecutor()) {
      var inFlight = threads.submit(() -> call(get(ROOT+"/exports/"+unused+"/download"),investigator,null,403));
      try {
        assertTrue(opened.await(12,TimeUnit.SECONDS));
        call(post(ROOT+"/consents/"+withdrawn+"/withdraw"),patients.getFirst(),null,200);
      } finally { continueDownload.countDown(); }
      inFlight.get(12,TimeUnit.SECONDS);
    }
    assertEquals("INVALIDATED",datasets.get(requestDataset).status());
    call(get(ROOT+"/exports/"+unused+"/download"),investigator,null,403);
    call(get(ROOT+"/datasets/"+requestDataset+"/analytics"),investigator,null,403);
    var regenerated = datasets.generate(investigator,project,BOTH).dataset();
    worker.process(regenerated.id());
    assertEquals("AVAILABLE",datasets.get(regenerated.id()).status());
    call(post(ADMIN+"/projects/"+project+"/suspend"),administrator,new ReviewInput(1,"Review required",Set.of(),false),200);
    call(get(ROOT+"/datasets/"+regenerated.id()+"/analytics"),investigator,null,403);
    assertTrue(db.queryForObject("SELECT count(*) FROM research_audit WHERE outcome='DENIED'",Long.class) > 0);
  }

  @Test void revisionsExpireThePreviousScopeAndSmallGroupsRemainUnpublished() throws Exception {
    UUID investigator = user("RESEARCHER",true);
    UUID administrator = user("ADMIN",false);
    UUID project = create(investigator,AGE);
    UUID patient = cohort(1,24,Region.NORTH).getFirst();
    approve(investigator,administrator,project,AGE);
    consents.recruit(investigator,project);
    UUID oldConsent = consents.decide(patient,invitation(project,patient),new Grant(true,AGE,true)).id();
    var dataset = datasets.generate(investigator,project,AGE).dataset();
    worker.process(dataset.id());
    assertEquals("COHORT_SUPPRESSED",datasets.job(dataset.id()).failureCode());
    call(put(ROOT+"/projects/"+project),investigator,new Change(1,proposal(new Criteria(18,29,Region.NORTH),AGE)),200);
    call(post(ROOT+"/projects/"+project+"/datasets/generate"),investigator,null,403);
    assertEquals("EXPIRED",consents.get(patient,oldConsent,true).status());
    assertEquals(2,payload(call(get(ROOT+"/projects/"+project+"/versions"),investigator,null,200)).get("items").size());
  }

  @Test void expiredGenerationClaimCanBeRetriedWithoutPublishingTheAbandonedObject() throws Exception {
    UUID investigator=user("RESEARCHER",true);
    UUID project=create(investigator,AGE);
    List<UUID> patients=cohort(12,24,Region.NORTH);
    approve(investigator,user("ADMIN",false),project,AGE);
    consents.recruit(investigator,project);
    for (UUID patient : patients) consents.decide(patient,invitation(project,patient),new Grant(true,AGE,true));
    UUID dataset=datasets.generate(investigator,project,AGE).dataset().id();
    String abandoned=ResearchDatasets.key(dataset);
    byte[] candidate="{}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
    storage.uploadObject(abandoned,new java.io.ByteArrayInputStream(candidate),candidate.length,"application/json");
    db.update("""
        UPDATE research_dataset_jobs SET status='RUNNING',attempt_count=1,claim_token=?,
          started_at=now()-interval '6 minutes',lease_until=now()-interval '1 second' WHERE dataset_id=?
        """,UUID.randomUUID(),dataset);
    db.update("UPDATE research_datasets SET object_key=? WHERE id=?",abandoned,dataset);
    worker.maintenance();
    assertEquals("PENDING",datasets.job(dataset).status());
    assertEquals(1,db.queryForObject("SELECT count(*) FROM research_object_cleanup WHERE object_key=?",Integer.class,abandoned));
    worker.process(dataset);
    worker.process(dataset);
    assertEquals("COMPLETED",datasets.job(dataset).status());
    assertEquals("AVAILABLE",datasets.get(dataset).status());
    String published=db.queryForObject("SELECT object_key FROM research_datasets WHERE id=?",String.class,dataset);
    assertNotEquals(abandoned,published);
    assertTrue(storage.objectExists(published));
    db.update("UPDATE research_object_cleanup SET remove_after=now() WHERE object_key=?",abandoned);
    worker.maintenance();
    assertFalse(storage.objectExists(abandoned));
    assertEquals(2,db.queryForObject("SELECT attempt_count FROM research_dataset_jobs WHERE dataset_id=?",Integer.class,dataset));
  }

  @ParameterizedTest
  @ValueSource(strings={"WITHDRAWN","EXPIRED","SUSPENDED"})
  void concurrentRequestsShareAJobAndAChangeDuringStoragePreventsPublication(String change) throws Exception {
    UUID investigator = user("RESEARCHER",true);
    UUID administrator = user("ADMIN",false);
    List<UUID> patients = cohort(12,24,Region.NORTH);
    UUID project = create(investigator,AGE);
    approve(investigator,administrator,project,AGE);
    consents.recruit(investigator,project);
    UUID receipt = null;
    for (UUID patient : patients) {
      UUID id = consents.decide(patient,invitation(project,patient),new Grant(true,AGE,true)).id();
      if (receipt == null) receipt = id;
    }
    CountDownLatch uploading = new CountDownLatch(1);
    CountDownLatch resume = new CountDownLatch(1);
    try (var threads = Executors.newFixedThreadPool(3)) {
      var first = threads.submit(() -> datasets.generate(investigator,project,AGE).dataset().id());
      var second = threads.submit(() -> datasets.generate(investigator,project,AGE).dataset().id());
      UUID dataset = first.get(10,TimeUnit.SECONDS);
      assertEquals(dataset,second.get(10,TimeUnit.SECONDS));
      doAnswer(invocation -> {
        uploading.countDown();
        if (!resume.await(12,TimeUnit.SECONDS)) throw new IllegalStateException("Test upload gate timed out");
        return invocation.callRealMethod();
      }).when(storage).uploadObject(eq(ResearchDatasets.key(dataset)),any(),anyLong(),anyString());
      var publication = threads.submit(() -> worker.process(dataset));
      try {
        assertTrue(uploading.await(12,TimeUnit.SECONDS));
        if ("WITHDRAWN".equals(change)) consents.withdraw(patients.getFirst(),receipt);
        else if ("EXPIRED".equals(change))
          db.update("UPDATE research_consents SET expires_at=now()-interval '1 minute' WHERE id=?",receipt);
        else call(post(ADMIN+"/projects/"+project+"/suspend"),administrator,new ReviewInput(1,"Synthetic suspension",Set.of(),false),200);
      } finally { resume.countDown(); }
      publication.get(12,TimeUnit.SECONDS);
      if ("SUSPENDED".equals(change)) assertEquals("CANCELLED",datasets.job(dataset).status());
      else assertEquals("CONSENT_CHANGED",datasets.job(dataset).failureCode());
      assertFalse(storage.objectExists(ResearchDatasets.key(dataset)));
    }
  }

  private void approve(UUID investigator,UUID administrator,UUID project,Set<Category> scope) throws Exception {
    call(post(ROOT+"/projects/"+project+"/submit"),investigator,new VersionAction(1),200);
    call(post(ADMIN+"/projects/"+project+"/approve"),administrator,new ReviewInput(1,"Educator approval",scope,true),200);
  }

  private UUID create(UUID investigator,Set<Category> scope) throws Exception {
    return id(payload(call(post(ROOT+"/projects"),investigator,proposal(new Criteria(18,29,Region.NORTH),scope),201)).get("project"));
  }

  private Proposal proposal(Criteria criteria,Set<Category> scope) {
    return new Proposal("Synthetic study","Synthetic description","Survey aggregate cohorts","Synthetic teaching",
        "Aggregate bands","Only fixed safe dimensions",scope,criteria,30,10,true);
  }

  private List<UUID> cohort(int count,int age,Region region) {
    List<UUID> patients = new ArrayList<>();
    for (int i=0;i<count;i++) {
      UUID patient = user("PATIENT",false);
      db.update("UPDATE patient_profiles SET date_of_birth=? WHERE user_id=?",LocalDate.now().minusYears(age),patient);
      db.update("INSERT INTO research_synthetic_participants(patient_id,region) VALUES (?,?)",patient,region.name());
      patients.add(patient);
    }
    return patients;
  }

  private UUID user(String role,boolean approved) {
    UUID id = UUID.randomUUID();
    db.update("INSERT INTO users(id,email,password_hash,role,status) VALUES (?,?,'fixture',?,'ACTIVE')",id,id+"@example.test",role);
    if ("PATIENT".equals(role)) db.update("INSERT INTO patient_profiles(user_id,full_name) VALUES (?,'Synthetic Patient')",id);
    if ("RESEARCHER".equals(role)) db.update("""
        INSERT INTO researcher_profiles(user_id,full_name,institution,research_domain,verification_status)
        VALUES (?,'Fictional Researcher','Example Institute','Healthcare Systems',?)
        """,id,approved ? "APPROVED" : "PENDING");
    return id;
  }

  private UUID invitation(UUID project,UUID patient) {
    return db.queryForObject("SELECT id FROM research_consent_requests WHERE project_id=? AND patient_id=?",UUID.class,project,patient);
  }

  private static UUID id(JsonNode node) { return UUID.fromString(node.path("id").asText()); }
  private JsonNode payload(MvcResult result) throws Exception { return json.readTree(result.getResponse().getContentAsByteArray()); }

  private MvcResult call(MockHttpServletRequestBuilder request,UUID actor,Object input,int expected) throws Exception {
    var claims = new JWTClaimsSet.Builder().issuer("healthbridge").subject(actor.toString()).claim("purpose","access")
        .issueTime(new Date()).expirationTime(Date.from(Instant.now().plusSeconds(120))).build();
    var token = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.HS256).type(JOSEObjectType.JWT).build(),claims);
    token.sign(new MACSigner(new byte[32]));
    request.header("Authorization","Bearer "+token.serialize()).header("X-XSRF-TOKEN","test-csrf")
        .cookie(new Cookie("XSRF-TOKEN","test-csrf"));
    if (input!=null) request.contentType("application/json").content(json.writeValueAsString(input));
    return http.perform(request).andExpect(status().is(expected)).andReturn();
  }
}
