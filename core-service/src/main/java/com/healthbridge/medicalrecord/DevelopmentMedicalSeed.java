package com.healthbridge.medicalrecord;

import static com.healthbridge.medicalrecord.MedicalModels.*;
import java.io.*;
import java.nio.file.Files;
import java.time.LocalDate;
import java.util.*;
import org.apache.pdfbox.pdmodel.*;
import org.apache.pdfbox.pdmodel.font.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

@Component
@Profile("dev & !split-core")
@Order(300)
@ConditionalOnProperty(name="HEALTHBRIDGE_MEDICAL_DEMO_SEED",havingValue="true")
class DevelopmentMedicalSeed implements ApplicationRunner {
  private static final UUID PATIENT = UUID.fromString("00110000-0000-4000-8000-000000000021");
  private static final UUID DOCTOR = UUID.fromString("00110000-0000-4000-8000-000000000001");
  private static final UUID AFFILIATION = UUID.fromString("00110000-0000-4000-8000-000000000003");
  private static final UUID SLOT = UUID.fromString("00110000-0000-4000-8000-000000000022");
  private static final UUID VISIT = UUID.fromString("00110000-0000-4000-8000-000000000023");
  private static final LocalDate DATE = LocalDate.of(2024,1,1);
  private final JdbcTemplate db;
  private final TransactionTemplate transaction;
  private final BCryptPasswordEncoder passwords;
  private final String password;
  private final MedicalRecords records;
  private final MedicalDocuments documents;
  private final MedicalRecordAccess access;
  private final ClinicalRecords clinical;

  DevelopmentMedicalSeed(JdbcTemplate db,PlatformTransactionManager manager,BCryptPasswordEncoder passwords,
      @Value("${HEALTHBRIDGE_MEDICAL_DEMO_PASSWORD:}") String password,MedicalRecords records,
      MedicalDocuments documents,MedicalRecordAccess access,ClinicalRecords clinical) {
    this.db = db;
    transaction = new TransactionTemplate(manager);
    this.passwords = passwords;
    this.password = password;
    this.records = records;
    this.documents = documents;
    this.access = access;
    this.clinical = clinical;
  }

  @Override
  public void run(ApplicationArguments args) throws Exception {
    var patient = transaction.execute(status -> fixture());
    var owner = new Actor(patient,Role.PATIENT);
    var doctor = new Actor(DOCTOR,Role.DOCTOR);
    var lab = sample(owner,"LAB_REPORT","Synthetic laboratory report");
    var diagnostic = sample(owner,"DIAGNOSTIC_REPORT","Synthetic diagnostic document");
    var vaccination = sample(owner,"VACCINATION_RECORD","Synthetic vaccination record");
    if (lab.versionNumber()==1) records.update(owner,lab.id(),new RecordUpdate(1,lab.title(),
        "Synthetic educational sample. Updated demonstration metadata.",DATE,"Synthetic metadata revision"));
    var written = clinical.appointment(doctor,VISIT).authored();
    if (written.stream().noneMatch(item -> item.content().path("kind").asText().equals("NOTE"))) {
      var note = clinical.createNote(doctor,VISIT,new NoteInput("Synthetic consultation summary","Demonstration fixture only.",
          null,null,"Discussed record sharing controls.",null,null));
      clinical.finalizeRecord(doctor,ClinicalRecords.Kind.NOTE,note.id(),new Change(note.version(),"Synthetic publication"));
    }
    if (written.stream().noneMatch(item -> item.content().path("kind").asText().equals("PRESCRIPTION"))) {
      var item = new Medication("Educational demonstration item","Sample","Demo unit","Demo frequency","Demo duration",
          "Demo route","Synthetic placeholder.");
      var rx = clinical.createPrescription(doctor,VISIT,new PrescriptionInput("Synthetic sample only.","",List.of(item),null,null));
      clinical.finalizeRecord(doctor,ClinicalRecords.Kind.PRESCRIPTION,rx.id(),new Change(rx.version(),"Synthetic issue"));
    }
    ensureRequest(owner,doctor,diagnostic.id(),"Pending");
    ensureRequest(owner,doctor,lab.id(),"Approved");
    ensureRequest(owner,doctor,lab.id(),"Expired");
    ensureRequest(owner,doctor,vaccination.id(),"Revoked");
  }

  private UUID fixture() {
    var existing = db.query("SELECT user_id FROM patient_profiles WHERE user_id=?",(r,i) -> r.getObject(1,UUID.class),PATIENT)
        .stream().findFirst();
    if (existing.isEmpty()) {
      if (password.isBlank()) throw new IllegalStateException("Set HEALTHBRIDGE_MEDICAL_DEMO_PASSWORD to provision the synthetic records account.");
      db.update("""
          INSERT INTO users(id,email,password_hash,role,status) VALUES (?,'medical-demo@example.test',?,'PATIENT','ACTIVE')
          """,PATIENT,passwords.encode(password));
      db.update("INSERT INTO patient_profiles(user_id,full_name) VALUES (?,'Synthetic Medical Example')",PATIENT);
    }
    db.update("""
        INSERT INTO appointment_slots(id,doctor_id,affiliation_id,schedule_id,starts_at,ends_at,status,created_at,updated_at)
        SELECT ?,?,affiliation_id,id,TIMESTAMPTZ '2024-01-01 03:30Z',TIMESTAMPTZ '2024-01-01 04:00Z','BOOKED',now(),now()
        FROM doctor_schedules WHERE affiliation_id=? ORDER BY id LIMIT 1 ON CONFLICT (id) DO NOTHING
        """,SLOT,DOCTOR,AFFILIATION);
    db.update("""
        INSERT INTO appointments(id,reference,patient_id,doctor_id,affiliation_id,slot_id,starts_at,ends_at,mode,status,
          fee,currency,created_at,updated_at)
        SELECT ?,'HB-MEDICAL-DEMO',?,doctor_id,affiliation_id,id,starts_at,ends_at,'IN_PERSON','COMPLETED',
          500,'INR',now(),now() FROM appointment_slots WHERE id=? ON CONFLICT (id) DO NOTHING
        """,VISIT,PATIENT,SLOT);
    return PATIENT;
  }

  private RecordCard sample(Actor owner,String category,String title) throws IOException {
    var found = records.patientList(owner,new Search(title,null,null,null,null,true),0,10).items().stream()
        .filter(item -> item.title().equals(title)).findFirst();
    var record = found.orElseGet(() -> records.create(owner,new RecordInput(records.clinicalCategory(category),title,
        "Synthetic educational sample.",DATE,null)).record());
    var detail = records.detail(owner,record.id());
    if (detail.documents().stream().noneMatch(doc -> Set.of(DocumentState.AVAILABLE,DocumentState.QUARANTINED).contains(doc.status())))
      documents.upload(owner,record.id(),new FixturePdf(category.toLowerCase(Locale.ROOT)+".pdf",pdf(title)));
    return record;
  }

  private void ensureRequest(Actor owner,Actor doctor,UUID record,String scenario) {
    var purpose = "Synthetic "+scenario.toLowerCase(Locale.ROOT)+" demonstration";
    var existing = db.query("""
        SELECT id,request_status FROM medical_record_access_requests WHERE requested_record_id=? AND access_purpose=?
        """,(r,i) -> Map.entry(r.getObject(1,UUID.class),r.getString(2)),record,purpose).stream().findFirst();
    if (existing.isPresent() && !existing.get().getValue().equals("PENDING")) return;
    var id = existing.map(Map.Entry::getKey).orElseGet(() ->
        access.request(doctor,record,new RequestInput(VISIT,Scope.DOWNLOAD,purpose)).id());
    if (scenario.equals("Pending")) return;
    var duration = access.durations(owner).getFirst();
    var grant = access.approve(owner,id,new Approval(duration,Scope.DOWNLOAD));
    if (scenario.equals("Revoked")) access.revoke(owner,grant.id());
    if (scenario.equals("Expired")) {
      db.update("""
          UPDATE medical_record_access_grants SET granted_at=now()-interval '2 days',expires_at=now()-interval '1 day'
          WHERE id=?
          """,grant.id());
      access.expire();
    }
  }

  private static byte[] pdf(String title) throws IOException {
    try (var pdf = new PDDocument(); var bytes = new ByteArrayOutputStream()) {
      var page = new PDPage();
      pdf.addPage(page);
      try (var output = new PDPageContentStream(pdf,page)) {
        output.beginText();
        output.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD),14);
        output.newLineAtOffset(50,740);
        output.showText("SYNTHETIC EDUCATIONAL SAMPLE");
        output.newLineAtOffset(0,-25);
        output.showText(title);
        output.endText();
      }
      pdf.save(bytes);
      return bytes.toByteArray();
    }
  }

  private record FixturePdf(String name,byte[] content) implements MultipartFile {
    @Override public String getName() { return "file"; }
    @Override public String getOriginalFilename() { return name; }
    @Override public String getContentType() { return "application/pdf"; }
    @Override public boolean isEmpty() { return false; }
    @Override public long getSize() { return content.length; }
    @Override public byte[] getBytes() { return content.clone(); }
    @Override public InputStream getInputStream() { return new ByteArrayInputStream(content); }
    @Override public void transferTo(File destination) throws IOException { Files.write(destination.toPath(),content); }
  }
}
