package com.healthbridge.medicalrecord;

import static com.healthbridge.medicalrecord.MedicalAudit.*;
import static com.healthbridge.medicalrecord.MedicalModels.*;
import com.fasterxml.jackson.databind.*;
import com.healthbridge.appointment.InAppNotifications;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class ClinicalRecords {
  enum Kind {
    NOTE("consultation_notes","CONSULTATION_NOTE","Consultation note"),
    PRESCRIPTION("prescriptions","PRESCRIPTION","Prescription");

    final String table;
    final String category;
    final String title;

    Kind(String table,String category,String title) {
      this.table = table;
      this.category = category;
      this.title = title;
    }
  }

  private record Entry(UUID id,UUID record,UUID appointment,UUID doctor,OffsetDateTime issuedAt) {}

  private final JdbcTemplate db;
  private final MedicalRecords records;
  private final MedicalRecordAuthorization authorization;
  private final MedicalAudit audit;
  private final InAppNotifications notifications;
  private final ObjectMapper json;

  ClinicalRecords(JdbcTemplate db,MedicalRecords records,MedicalRecordAuthorization authorization,MedicalAudit audit,
      InAppNotifications notifications,ObjectMapper json) {
    this.db = db;
    this.records = records;
    this.authorization = authorization;
    this.audit = audit;
    this.notifications = notifications;
    this.json = json;
  }

  @Transactional
  public Clinical createNote(Actor doctor,UUID appointment,NoteInput body) {
    var visit = authorization.appointment(doctor,appointment,true);
    ensureDraftAllowed(visit);
    var record = draft(doctor,visit,Kind.NOTE,noteContent(body));
    var id = db.queryForObject("""
        INSERT INTO consultation_notes(medical_record_id,appointment_id,doctor_id,patient_id,
          consultation_summary,clinical_observations,follow_up_instructions)
        VALUES (?,?,?,?,?,?,?) RETURNING id
        """,UUID.class,record,visit.id(),doctor.id(),visit.patientId(),body.summary().strip(),
        optional(body.observations()),optional(body.followUp()));
    return load(doctor,Kind.NOTE,id,false);
  }

  @Transactional
  public Clinical createPrescription(Actor doctor,UUID appointment,PrescriptionInput body) {
    var visit = authorization.appointment(doctor,appointment,true);
    ensureDraftAllowed(visit);
    var record = draft(doctor,visit,Kind.PRESCRIPTION,prescriptionContent(body));
    var id = db.queryForObject("""
        INSERT INTO prescriptions(medical_record_id,appointment_id,doctor_id,patient_id,prescription_status,instructions)
        VALUES (?,?,?,?,'DRAFT',?) RETURNING id
        """,UUID.class,record,visit.id(),doctor.id(),visit.patientId(),optional(body.instructions()));
    items(id,record,records.version(record,1).id(),body.items());
    return load(doctor,Kind.PRESCRIPTION,id,false);
  }

  @Transactional
  public Clinical updateNote(Actor doctor,UUID id,NoteInput body) {
    var entry = authored(doctor,Kind.NOTE,id);
    var visit = authorization.appointment(doctor,entry.appointment(),true);
    ensureDraftAllowed(visit);
    var head = authorization.find(entry.record(),true).orElseThrow(MedicalErrors::denied);
    var current = records.version(head.id(),head.version());
    records.advance(doctor,head,expected(body.expectedVersion()),current.title(),current.description(),current.recordDate(),
        current.status(),noteContent(body),reason(body.changeReason()));
    db.update("""
        UPDATE consultation_notes SET consultation_summary=?,clinical_observations=?,follow_up_instructions=?,updated_at=now()
        WHERE id=?
        """,body.summary().strip(),optional(body.observations()),optional(body.followUp()),id);
    return load(doctor,Kind.NOTE,id,false);
  }

  @Transactional
  public Clinical updatePrescription(Actor doctor,UUID id,PrescriptionInput body) {
    var entry = authored(doctor,Kind.PRESCRIPTION,id);
    var visit = authorization.appointment(doctor,entry.appointment(),true);
    ensureDraftAllowed(visit);
    var head = authorization.find(entry.record(),true).orElseThrow(MedicalErrors::denied);
    var current = records.version(head.id(),head.version());
    if (current.status()==State.ACTIVE && body.items().isEmpty()) throw MedicalErrors.invalid("Add at least one medication item.");
    var content = prescriptionContent(body);
    if (current.status()==State.ACTIVE) content.put("issuedAt",entry.issuedAt().toString());
    var version = records.advance(doctor,head,expected(body.expectedVersion()),current.title(),current.description(),
        current.recordDate(),current.status(),content,reason(body.changeReason()));
    items(id,head.id(),version,body.items());
    db.update("UPDATE prescriptions SET instructions=?,updated_at=now() WHERE id=?",optional(body.instructions()),id);
    if (current.status()==State.ACTIVE) notify(visit.patientId(),head.id(),Kind.PRESCRIPTION);
    return load(doctor,Kind.PRESCRIPTION,id,false);
  }

  @Transactional
  public Clinical finalizeRecord(Actor doctor,Kind kind,UUID id,Change change) {
    var entry = authored(doctor,kind,id);
    var visit = authorization.appointment(doctor,entry.appointment(),true);
    if (!visit.status().equals("COMPLETED")) throw MedicalErrors.conflict("Complete the consultation before publishing clinical records.");
    var head = authorization.find(entry.record(),true).orElseThrow(MedicalErrors::denied);
    if (head.state()!=State.DRAFT) throw MedicalErrors.conflict("This clinical record has already been published.");
    var current = records.version(head.id(),head.version());
    var content = current.clinicalContent().deepCopy();
    if (kind==Kind.PRESCRIPTION && content.path("items").isEmpty())
      throw MedicalErrors.invalid("Add at least one medication item before issuing this prescription.");
    var now = OffsetDateTime.now(ZoneOffset.UTC);
    if (kind==Kind.PRESCRIPTION) ((com.fasterxml.jackson.databind.node.ObjectNode)content).put("issuedAt",now.toString());
    var version = records.advance(doctor,head,change.expectedVersion(),current.title(),current.description(),current.recordDate(),
        State.ACTIVE,content,change.changeReason());
    if (kind==Kind.PRESCRIPTION) {
      db.update("""
          UPDATE prescriptions SET prescription_status='ISSUED',issued_at=?,updated_at=now() WHERE id=?
          """,now,id);
      db.update("""
          INSERT INTO prescription_items(prescription_id,medical_record_id,medical_record_version_id,item_order,
            medication_name,dosage,dosage_unit,frequency,duration,route,instructions)
          SELECT prescription_id,medical_record_id,?,item_order,medication_name,dosage,dosage_unit,frequency,duration,route,instructions
          FROM prescription_items WHERE prescription_id=? AND medical_record_version_id=?
          """,version,id,current.id());
    }
    audit.success(doctor.id(),visit.patientId(),head.id(),null,
        kind==Kind.NOTE ? "CONSULTATION_NOTE_FINALIZED" : "PRESCRIPTION_ISSUED","CLINICAL_PUBLICATION");
    notify(visit.patientId(),head.id(),kind);
    return load(doctor,kind,id,false);
  }

  Clinical load(Actor actor,Kind kind,UUID id,boolean log) {
    var entry = entry(kind,id).orElseThrow(() -> authorization.denied(actor,null,null,"CLINICAL_VIEW"));
    var permit = authorization.view(actor,entry.record(),"CLINICAL_VIEW");
    var version = records.version(entry.record(),permit.visibleVersion());
    if (log) audit.success(actor.id(),permit.head().patient(),entry.record(),null,"RECORD_VIEWED","CLINICAL_DETAIL");
    var issuedAt = version.clinicalContent().path("issuedAt").asText(null);
    return new Clinical(entry.id(),entry.record(),entry.appointment(),version.number(),version.status(),version.clinicalContent(),
        issuedAt==null ? null : OffsetDateTime.parse(issuedAt));
  }

  AppointmentRecords appointment(Actor doctor,UUID id) {
    var visit = authorization.appointment(doctor,id,false);
    var notes = new ArrayList<Clinical>();
    for (var kind : Kind.values()) {
      var entries = db.queryForList("SELECT id FROM "+kind.table+" WHERE appointment_id=? AND doctor_id=?",UUID.class,id,doctor.id());
      for (var entry : entries) notes.add(load(doctor,kind,entry,true));
    }
    return new AppointmentRecords(visit,List.copyOf(notes),records.shared(doctor,visit.patientId(),0,50).items());
  }

  Page<RecordCard> prescriptions(Actor patient,int page,int size) {
    var category = db.queryForObject("SELECT id FROM medical_record_categories WHERE category_code='PRESCRIPTION'",UUID.class);
    return records.issuedPrescriptions(patient,category,page,size);
  }

  private Entry authored(Actor doctor,Kind kind,UUID id) {
    authorization.verifiedDoctor(doctor,"CLINICAL_WRITE");
    var entry = entry(kind,id).orElseThrow(() -> authorization.denied(doctor,null,null,"CLINICAL_WRITE"));
    if (!entry.doctor().equals(doctor.id())) {
      var head = authorization.find(entry.record(),false).orElse(null);
      throw authorization.denied(doctor,head,null,"CLINICAL_WRITE");
    }
    return entry;
  }

  private Optional<Entry> entry(Kind kind,UUID id) {
    var issued = kind==Kind.PRESCRIPTION ? "issued_at" : "NULL::timestamptz AS issued_at";
    return db.query("SELECT id,medical_record_id,appointment_id,doctor_id,"+issued+" FROM "+kind.table+" WHERE id=?",
        (r,i) -> new Entry(id(r,"id"),id(r,"medical_record_id"),id(r,"appointment_id"),id(r,"doctor_id"),time(r,"issued_at")),
        id).stream().findFirst();
  }

  private UUID draft(Actor doctor,Appointment visit,Kind kind,JsonNode content) {
    return records.createHead(doctor,visit.patientId(),visit.id(),records.clinicalCategory(kind.category),
        kind.title,"",visit.date(),State.DRAFT,content);
  }

  private JsonNode noteContent(NoteInput body) {
    return json.createObjectNode().put("kind","NOTE").put("summary",body.summary().strip())
        .put("observations",optional(body.observations())).put("diagnosis",optional(body.diagnosis()))
        .put("treatment",optional(body.treatment())).put("followUp",optional(body.followUp()));
  }

  private com.fasterxml.jackson.databind.node.ObjectNode prescriptionContent(PrescriptionInput body) {
    var content = json.createObjectNode().put("kind","PRESCRIPTION").put("instructions",optional(body.instructions()))
        .put("followUp",optional(body.followUp()));
    content.set("items",json.valueToTree(body.items()));
    return content;
  }

  private void items(UUID prescription,UUID record,UUID version,List<Medication> items) {
    int position = 1;
    for (var item : items) {
      db.update("""
          INSERT INTO prescription_items(prescription_id,medical_record_id,medical_record_version_id,item_order,
            medication_name,dosage,dosage_unit,frequency,duration,route,instructions) VALUES (?,?,?,?,?,?,?,?,?,?,?)
          """,prescription,record,version,position++,item.name().strip(),item.dosage().strip(),item.unit().strip(),
          item.frequency().strip(),item.duration().strip(),item.route().strip(),optional(item.instructions()));
    }
  }

  private void notify(UUID patient,UUID record,Kind kind) {
    notifications.add(patient,kind==Kind.NOTE ? "MEDICAL_RECORD_CREATED" : "PRESCRIPTION_ISSUED",
        "A clinical record is available","Open Medical records to view an update from your clinician.",record,
        OffsetDateTime.now(ZoneOffset.UTC));
  }

  private static int expected(Integer version) {
    if (version==null) throw MedicalErrors.invalid("Provide the version being edited.");
    return version;
  }

  private static String reason(String reason) {
    if (reason==null || reason.isBlank()) throw MedicalErrors.invalid("Enter a reason for the version change.");
    return reason;
  }

  private static void ensureDraftAllowed(Appointment visit) {
    if (!Set.of("CHECKED_IN","COMPLETED").contains(visit.status()))
      throw MedicalErrors.conflict("Clinical documentation is available after patient check-in.");
  }
}
