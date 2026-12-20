package com.healthbridge.medicalrecord;

import static com.healthbridge.document.DocumentSecurityScanner.Result.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import com.fasterxml.jackson.databind.*;
import com.healthbridge.document.DocumentSecurityScanner;
import com.healthbridge.storage.ObjectStorageService;
import com.healthbridge.storage.StorageUnavailable;
import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.*;
import io.minio.*;
import jakarta.servlet.http.Cookie;
import java.io.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.apache.pdfbox.pdmodel.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.*;
import org.springframework.test.context.bean.override.mockito.*;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.*;
import org.testcontainers.utility.DockerImageName;

@SpringBootTest(properties={"HEALTHBRIDGE_JWT_SECRET=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
    "HEALTHBRIDGE_ADMIN_EMAIL=", "HEALTHBRIDGE_ADMIN_PASSWORD=", "healthbridge.appointments.scheduling-enabled=false",
    "HEALTHBRIDGE_MEDICAL_MAX_FILE_SIZE=1MB", "HEALTHBRIDGE_MEDICAL_DEMO_SEED=false"})
@AutoConfigureMockMvc
@Testcontainers
class MedicalRecordIntegrationTest {
  private static final String ROOT = "/api/v1/medical-records";
  private static final String TEST_ACCESS = "medical-test-user";
  private static final String TEST_SECRET = "synthetic-test-secret-"+UUID.randomUUID();
  private static final String BUCKET = "isolated-medical-record-tests";

  @Container static PostgreSQLContainer<?> pg = new PostgreSQLContainer<>("postgres:17");
  @Container static GenericContainer<?> minio = new GenericContainer<>(DockerImageName.parse("healthbridge-storage:2026-12-16"))
      .withEnv("MINIO_ROOT_USER",TEST_ACCESS).withEnv("MINIO_ROOT_PASSWORD",TEST_SECRET)
      .withCommand("server","/data").withExposedPorts(9000).waitingFor(Wait.forHttp("/minio/health/ready"));

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry r) {
    r.add("spring.datasource.url",pg::getJdbcUrl);
    r.add("spring.datasource.username",pg::getUsername);
    r.add("spring.datasource.password",pg::getPassword);
    r.add("MINIO_ENDPOINT",MedicalRecordIntegrationTest::endpoint);
    r.add("MINIO_ACCESS_KEY",() -> TEST_ACCESS);
    r.add("MINIO_SECRET_KEY",() -> TEST_SECRET);
    r.add("MINIO_MEDICAL_RECORDS_BUCKET",() -> BUCKET);
  }

  @BeforeAll static void bucket() throws Exception {
    try (var client = MinioClient.builder().endpoint(endpoint()).credentials(TEST_ACCESS,TEST_SECRET).build()) {
      client.makeBucket(MakeBucketArgs.builder().bucket(BUCKET).build());
    }
  }

  static String endpoint() { return "http://"+minio.getHost()+":"+minio.getMappedPort(9000); }

  @Autowired JdbcTemplate db;
  @Autowired MockMvc http;
  @Autowired ObjectMapper json;
  @Autowired MedicalDocuments documents;
  @Autowired MedicalRecordAccess access;
  @MockitoBean DocumentSecurityScanner scanner;
  @MockitoSpyBean ObjectStorageService storage;

  @BeforeEach void scannerPasses() { when(scanner.scan(any())).thenReturn(PASSED); }

  @Test void ownerUploadsDownloadsAndFindsRecordsWhileOtherRolesAndTamperedIdsAreDenied() throws Exception {
    var patient = user("PATIENT");
    var record = create(patient,"Synthetic Laboratory Report");
    var file = pdf();
    var attachment = upload(patient,record,"sample.pdf","application/pdf",file,201);
    assertEquals("AVAILABLE",attachment.path("status").asText());
    assertEquals("PASSED",attachment.path("scanStatus").asText());
    assertFalse(attachment.toString().contains("medical/"));
    var doc = uuid(attachment,"id");
    var response = perform(get(download(record,doc)),patient,null,200);
    assertArrayEquals(file,response.getResponse().getContentAsByteArray());
    assertEquals("no-store",response.getResponse().getHeader("Cache-Control"));
    assertTrue(response.getResponse().getHeader("Content-Disposition").startsWith("attachment"));
    assertEquals("nosniff",response.getResponse().getHeader("X-Content-Type-Options"));
    assertEquals(1,body(perform(get(ROOT+"/me").param("title","laboratory"),patient,null,200)).path("items").size());
    var other = user("PATIENT");
    perform(get(ROOT+"/"+record),other,null,404);
    perform(get(download(record,doc)),other,null,404);
    perform(get(download(record,doc)),user("RESEARCHER"),null,404);
    perform(get(download(record,doc)),user("ADMIN"),null,404);
    perform(get(download(record,doc)),user("DOCTOR"),null,404);
    perform(get(download(create(patient,"Unrelated record"),doc)),patient,null,404);
    var history = body(perform(get(ROOT+"/"+record+"/access-history"),patient,null,200));
    assertTrue(history.toString().contains("DOCUMENT_DOWNLOADED"));
    assertTrue(history.toString().contains("ACCESS_DENIED"));
  }

  @Test void rejectsExecutableUnsupportedAndOversizeAndBlocksQuarantinedDownload() throws Exception {
    var patient = user("PATIENT");
    var record = create(patient,"Synthetic vaccination");
    upload(patient,record,"lookalike.pdf","application/pdf",new byte[]{77,90,1},415);
    upload(patient,record,"archive.zip","application/zip",new byte[]{1,2,3},415);
    upload(patient,record,"oversize.pdf","application/pdf",new byte[1024*1024+1],413);
    when(scanner.scan(any())).thenReturn(UNAVAILABLE);
    var protectedFile = upload(patient,record,"quarantine.pdf","application/pdf",pdf(),201);
    var doc = uuid(protectedFile,"id");
    assertEquals("QUARANTINED",protectedFile.path("status").asText());
    perform(get(download(record,doc)),patient,null,404);
    db.update("UPDATE medical_record_documents SET updated_at=now()-interval '2 minutes' WHERE id=?",doc);
    when(scanner.scan(any())).thenReturn(PASSED);
    documents.reconcile();
    perform(get(download(record,doc)),patient,null,200);
  }

  @Test void approvalIsRecordScopedVersionPinnedAndRevocableAndExpiredGrantsAreDenied() throws Exception {
    var patient = user("PATIENT");
    var doctor = user("DOCTOR");
    var unrelated = user("DOCTOR");
    var appointment = appointment(patient,doctor,"CONFIRMED");
    var record = create(patient,"Synthetic shared record");
    var otherRecord = create(patient,"Synthetic private record");
    var doc = uuid(upload(patient,record,"original.pdf","application/pdf",pdf(),201),"id");
    perform(post(ROOT+"/"+record+"/access-requests"),unrelated,request(appointment,"DOWNLOAD"),404);
    perform(get(ROOT+"/"+record),doctor,null,404);
    var read = uuid(body(perform(post(ROOT+"/"+record+"/access-requests"),doctor,request(appointment,"READ"),201)),"id");
    perform(post(ROOT+"/access-requests/"+read+"/approve"),patient,Map.of("durationDays",1,"scope","DOWNLOAD"),400);
    var readGrant = uuid(body(perform(post(ROOT+"/access-requests/"+read+"/approve"),patient,
        Map.of("durationDays",1,"scope","READ"),200)),"id");
    perform(get(ROOT+"/"+record),doctor,null,200);
    assertFalse(body(perform(get(ROOT+"/"+record+"/documents"),doctor,null,200)).get(0).path("canDownload").asBoolean());
    perform(get(download(record,doc)),doctor,null,404);
    perform(get(ROOT+"/"+otherRecord),doctor,null,404);
    var changed = body(perform(put(ROOT+"/"+record),patient,update(1,"Updated record"),200));
    assertEquals(2,changed.path("record").path("versionNumber").asInt());
    assertEquals(1,body(perform(get(ROOT+"/"+record),doctor,null,200)).path("record").path("versionNumber").asInt());
    perform(post(ROOT+"/access-grants/"+readGrant+"/revoke"),patient,null,200);
    perform(get(ROOT+"/"+record),doctor,null,404);
    var rejected = uuid(body(perform(post(ROOT+"/"+record+"/access-requests"),doctor,request(appointment,"DOWNLOAD"),201)),"id");
    assertEquals("REJECTED",body(perform(post(ROOT+"/access-requests/"+rejected+"/reject"),patient,null,200)).path("status").asText());
    perform(get(ROOT+"/"+record),doctor,null,404);
    var request = uuid(body(perform(post(ROOT+"/"+record+"/access-requests"),doctor,request(appointment,"DOWNLOAD"),201)),"id");
    var grant = uuid(body(perform(post(ROOT+"/access-requests/"+request+"/approve"),patient,
        Map.of("durationDays",1,"scope","DOWNLOAD"),200)),"id");
    var late = uuid(upload(patient,record,"late.pdf","application/pdf",pdf(),201),"id");
    perform(get(download(record,doc)),doctor,null,200);
    perform(get(download(record,late)),doctor,null,404);
    db.update("UPDATE medical_record_access_grants SET granted_at=now()-interval '2 days',expires_at=now()-interval '1 day' WHERE id=?",grant);
    perform(get(download(record,doc)),doctor,null,404);
    access.expire();
    assertEquals("EXPIRED",db.queryForObject("SELECT grant_status FROM medical_record_access_grants WHERE id=?",String.class,grant));
    assertTrue(body(perform(get("/api/v1/notifications"),doctor,null,200)).toString().contains("RECORD_ACCESS_EXPIRED"));
  }

  @Test void clinicalPublicationRequiresCompletionPreservesVersionsAndRejectsPatientEdits() throws Exception {
    var patient = user("PATIENT");
    var doctor = user("DOCTOR");
    var visit = appointment(patient,doctor,"CHECKED_IN");
    var base = "/api/v1/doctors/me/appointments/"+visit;
    var note = body(perform(post(base+"/consultation-notes"),doctor,Map.of("summary","Synthetic consultation summary"),201));
    var noteId = uuid(note,"id");
    var noteRecord = uuid(note,"recordId");
    perform(get(ROOT+"/"+noteRecord),patient,null,404);
    perform(post("/api/v1/consultation-notes/"+noteId+"/finalize"),doctor,publication(1),409);
    var rx = body(perform(post(base+"/prescriptions"),doctor,Map.of("items",List.of(Map.of("name","Synthetic demonstration item",
        "dosage","1","unit","demo unit","frequency","demonstration","duration","demonstration","route","demo route"))),201));
    var rxId = uuid(rx,"id");
    perform(get("/api/v1/prescriptions/"+rxId),patient,null,404);
    perform(post("/api/v1/doctors/me/appointments/"+visit+"/complete"),doctor,null,200);
    perform(post("/api/v1/consultation-notes/"+noteId+"/finalize"),doctor,publication(1),200);
    perform(post("/api/v1/prescriptions/"+rxId+"/issue"),doctor,publication(1),200);
    assertTrue(body(perform(get("/api/v1/prescriptions/"+rxId),patient,null,200)).toString().contains("Synthetic demonstration item"));
    assertEquals(1,body(perform(get("/api/v1/prescriptions/me"),patient,null,200)).path("items").size());
    perform(put("/api/v1/prescriptions/"+rxId),patient,Map.of("items",List.of()),403);
    perform(put(ROOT+"/"+uuid(rx,"recordId")),patient,update(2,"Altered"),404);
    var start = new CountDownLatch(1);
    try (var executor = Executors.newFixedThreadPool(2)) {
      Callable<Integer> revise = () -> {
        start.await();
        return perform(put("/api/v1/consultation-notes/"+noteId),doctor,
            Map.of("summary","Synthetic corrected notes","expectedVersion",2,"changeReason","Synthetic correction"),0)
            .getResponse().getStatus();
      };
      var one = executor.submit(revise);
      var two = executor.submit(revise);
      start.countDown();
      assertEquals(List.of(200,409),List.of(one.get(15,TimeUnit.SECONDS),two.get(15,TimeUnit.SECONDS)).stream().sorted().toList());
    }
    var versions = body(perform(get(ROOT+"/"+noteRecord+"/versions"),patient,null,200)).path("items");
    assertEquals(2,versions.size());
    assertEquals("Synthetic consultation summary",versions.get(1).path("clinicalContent").path("summary").asText());
    assertEquals(2,db.queryForObject("SELECT count(*) FROM prescription_items WHERE prescription_id=?",Integer.class,rxId));
    var category = db.queryForObject("SELECT id FROM medical_record_categories WHERE category_code='OTHER'",UUID.class);
    var supplement = Map.of("categoryId",category,"title","Synthetic supplement","recordDate","2025-01-01","supplementTo",noteRecord);
    assertEquals(noteRecord,uuid(body(perform(post(ROOT),patient,supplement,201)).path("record"),"supplementedRecordId"));
    perform(post(ROOT),user("PATIENT"),supplement,404);
  }

  @Test void storageFailuresAndDatabaseCommitFailureLeaveSafeRecoverableState() throws Exception {
    var patient = user("PATIENT");
    var record = create(patient,"Synthetic transfer");
    doThrow(new StorageUnavailable()).when(storage).uploadObject(any(),any(),anyLong(),any());
    upload(patient,record,"failed.pdf","application/pdf",pdf(),503);
    reset(storage);
    var pending = uuid(upload(patient,record,"valid.pdf","application/pdf",pdf(),201),"id");
    String protectedKey = db.queryForObject("SELECT storage_object_key FROM medical_record_documents WHERE id=?",String.class,pending);
    db.update("UPDATE medical_record_documents SET updated_at=now()-interval '2 hours' WHERE id=?",pending);
    var stale = UUID.randomUUID();
    var staleKey = "medical/"+UUID.randomUUID();
    db.update("""
        INSERT INTO medical_record_documents(id,medical_record_version_id,storage_object_key,original_filename,safe_display_filename,
          content_type,file_size,document_status,uploaded_by_user_id,updated_at)
        SELECT ?,id,?,'old.pdf','old.pdf','application/pdf',100,'UPLOADING',?,now()-interval '2 hours'
        FROM medical_record_versions WHERE medical_record_id=?
        """,stale,staleKey,patient,record);
    byte[] file = pdf();
    storage.uploadObject(staleKey,new ByteArrayInputStream(file),file.length,"application/pdf");
    doThrow(new StorageUnavailable()).when(storage).deleteObject(staleKey);
    documents.reconcile();
    assertTrue(storage.objectExists(staleKey));
    assertEquals("FAILED",db.queryForObject("SELECT document_status FROM medical_record_documents WHERE id=?",String.class,stale));
    reset(storage);
    documents.reconcile();
    assertFalse(storage.objectExists(staleKey));
    assertTrue(storage.objectExists(protectedKey));
    perform(get(download(record,pending)),patient,null,200);
    var orphanKey = "medical/"+UUID.randomUUID();
    storage.uploadObject(orphanKey,new ByteArrayInputStream(file),file.length,"application/pdf");
    var old = Instant.now().minus(Duration.ofHours(2));
    doReturn(List.of(new ObjectStorageService.Metadata(orphanKey,file.length,old),
        new ObjectStorageService.Metadata(protectedKey,file.length,old))).when(storage).listObjects(nullable(String.class));
    documents.reconcile();
    assertFalse(storage.objectExists(orphanKey));
    assertTrue(storage.objectExists(protectedKey));
    reset(storage);

    db.execute("""
        CREATE FUNCTION fail_document_publication() RETURNS trigger LANGUAGE plpgsql AS $$
        BEGIN RAISE EXCEPTION 'synthetic commit failure'; END $$;
        CREATE CONSTRAINT TRIGGER test_fail_document_publication AFTER UPDATE ON medical_record_documents
          DEFERRABLE INITIALLY DEFERRED FOR EACH ROW WHEN (NEW.document_status='AVAILABLE' AND NEW.original_filename='commit-fail.pdf')
          EXECUTE FUNCTION fail_document_publication()
        """);
    try {
      assertThrows(Exception.class,() -> upload(patient,record,"commit-fail.pdf","application/pdf",file,0));
      assertEquals("FAILED",db.queryForObject("""
          SELECT document_status FROM medical_record_documents WHERE original_filename='commit-fail.pdf'
          """,String.class));
      documents.reconcile();
      assertTrue(storage.objectExists(protectedKey));
    } finally {
      db.execute("DROP TRIGGER test_fail_document_publication ON medical_record_documents; DROP FUNCTION fail_document_publication()");
    }
  }

  @Test void administrationExposesOperationalCountsAndCanManageCategoriesOnly() throws Exception {
    var admin = user("ADMIN");
    var patient = user("PATIENT");
    perform(get("/api/v1/admin/storage/statistics"),patient,null,403);
    assertEquals("UP",body(perform(get("/api/v1/admin/storage/health"),admin,null,200)).path("status").asText());
    var category = uuid(body(perform(post("/api/v1/admin/medical-record-categories"),admin,
        Map.of("code","SYNTHETIC_CATEGORY","name","Synthetic fixtures","description","Demo","active",true),201)),"id");
    perform(put("/api/v1/admin/medical-record-categories/"+category),admin,
        Map.of("code","SYNTHETIC_CATEGORY","name","Synthetic fixtures","description","Demo","active",false),200);
    perform(post(ROOT),patient,Map.of("categoryId",category,"title","Inactive category record","recordDate","2025-01-01"),400);
    assertFalse(body(perform(get("/api/v1/admin/medical-records/audit-events"),admin,null,200)).toString().contains("patientId"));
  }

  private UUID user(String role) {
    var id = UUID.randomUUID();
    db.update("INSERT INTO users(id,email,password_hash,role,status) VALUES (?,?,'synthetic-test-hash',?,'ACTIVE')",id,id+"@example.test",role);
    if (role.equals("PATIENT")) db.update("INSERT INTO patient_profiles(user_id,full_name) VALUES (?,'Synthetic Patient')",id);
    if (role.equals("DOCTOR")) db.update("""
        INSERT INTO doctor_profiles(user_id,full_name,specialization,registration_number,experience_years,verification_status,schedule_zone)
        VALUES (?,'Synthetic Doctor','General Medicine',?,3,'APPROVED','UTC')
        """,id,id.toString());
    if (role.equals("RESEARCHER")) db.update("""
        INSERT INTO researcher_profiles(user_id,full_name,institution,research_domain) VALUES (?,'Synthetic Researcher','Example','Example')
        """,id);
    return id;
  }

  private UUID appointment(UUID patient,UUID doctor,String status) {
    var hospital = db.queryForObject("""
        INSERT INTO hospitals(name,city,address,zone,verification_status) VALUES ('Synthetic Hospital','Example','Example','UTC','APPROVED')
        RETURNING id
        """,UUID.class);
    var affiliation = db.queryForObject("""
        INSERT INTO doctor_hospital_affiliations(doctor_id,hospital_id,fee,mode,verification_status)
        VALUES (?,?,100,'IN_PERSON','APPROVED') RETURNING id
        """,UUID.class,doctor,hospital);
    var schedule = db.queryForObject("""
        INSERT INTO doctor_schedules(affiliation_id,weekday,start_time,end_time,duration_minutes)
        VALUES (?,1,'09:00','10:00',30) RETURNING id
        """,UUID.class,affiliation);
    var start = OffsetDateTime.now(ZoneOffset.UTC).minusMinutes(5).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
    var end = start.plusMinutes(30);
    var slot = db.queryForObject("""
        INSERT INTO appointment_slots(doctor_id,affiliation_id,schedule_id,starts_at,ends_at,status,created_at,updated_at)
        VALUES (?,?,?,?,?,'BOOKED',now(),now()) RETURNING id
        """,UUID.class,doctor,affiliation,schedule,start,end);
    return db.queryForObject("""
        INSERT INTO appointments(reference,patient_id,doctor_id,affiliation_id,slot_id,starts_at,ends_at,mode,fee,currency,status,
          created_at,updated_at) VALUES (?,?,?,?,?,?,?,'IN_PERSON',100,'INR',?,now(),now()) RETURNING id
        """,UUID.class,"HB-"+UUID.randomUUID(),patient,doctor,affiliation,slot,start,end,status);
  }

  private UUID create(UUID patient,String title) throws Exception {
    var category = db.queryForObject("SELECT id FROM medical_record_categories WHERE category_code='LAB_REPORT'",UUID.class);
    var created = body(perform(post(ROOT),patient,Map.of("categoryId",category,"title",title,"recordDate","2025-01-01"),201));
    return uuid(created.path("record"),"id");
  }

  private JsonNode upload(UUID actor,UUID record,String name,String type,byte[] content,int code) throws Exception {
    return body(perform(multipart(ROOT+"/"+record+"/documents").file(new MockMultipartFile("file",name,type,content)),
        actor,null,code));
  }

  private static String download(UUID record,UUID document) { return ROOT+"/"+record+"/documents/"+document+"/download"; }
  private static UUID uuid(JsonNode node,String property) { return UUID.fromString(node.path(property).asText()); }
  private static Map<String,Object> request(UUID visit,String scope) { return Map.of("appointmentId",visit,"scope",scope,"purpose","Synthetic follow-up"); }
  private static Map<String,Object> publication(int version) { return Map.of("expectedVersion",version,"changeReason","Synthetic publication"); }
  private static Map<String,Object> update(int version,String name) {
    return Map.of("expectedVersion",version,"title",name,"recordDate","2025-01-01","changeReason","Synthetic correction");
  }

  private static byte[] pdf() throws IOException {
    try (var pdf = new PDDocument(); var bytes = new ByteArrayOutputStream()) {
      pdf.addPage(new PDPage());
      pdf.save(bytes);
      return bytes.toByteArray();
    }
  }

  private JsonNode body(MvcResult result) throws IOException { return json.readTree(result.getResponse().getContentAsByteArray()); }

  private MvcResult perform(AbstractMockHttpServletRequestBuilder<?> request,UUID user,Object payload,int status) throws Exception {
    var claims = new JWTClaimsSet.Builder().issuer("healthbridge").subject(user.toString()).claim("purpose","access")
        .issueTime(new Date()).expirationTime(Date.from(Instant.now().plusSeconds(300))).build();
    var jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256),claims);
    jwt.sign(new MACSigner(new byte[32]));
    request.header("Authorization","Bearer "+jwt.serialize()).header("X-XSRF-TOKEN","test-csrf")
        .cookie(new Cookie("XSRF-TOKEN","test-csrf"));
    if (payload!=null) request.contentType("application/json").content(json.writeValueAsString(payload));
    var actions = http.perform(request);
    if (status!=0) actions.andExpect(status().is(status));
    return actions.andReturn();
  }
}
