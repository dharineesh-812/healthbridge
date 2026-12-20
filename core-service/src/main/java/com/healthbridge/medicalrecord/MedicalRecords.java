package com.healthbridge.medicalrecord;

import static com.healthbridge.medicalrecord.MedicalAudit.*;
import static com.healthbridge.medicalrecord.MedicalModels.*;
import static com.healthbridge.medicalrecord.MedicalRecordAuthorization.*;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.*;
import java.sql.*;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class MedicalRecords {
  private static final String CARDS = """
      SELECT r.id,r.category_id,r.source_type,r.appointment_id,r.supplemented_record_id,c.category_code,c.category_name,
        a.reference AS appointment_reference,d.full_name AS doctor_name,
        v.title_snapshot,v.description_snapshot,v.record_date_snapshot,v.record_status_snapshot,v.version_number,
        (SELECT count(*) FROM medical_record_documents f JOIN medical_record_versions dv ON dv.id=f.medical_record_version_id
          WHERE dv.medical_record_id=r.id AND dv.version_number<=v.version_number AND f.document_status='AVAILABLE'
            AND (CAST(:viewer AS uuid) IS NULL OR EXISTS (SELECT 1 FROM medical_record_access_grants g
              WHERE g.medical_record_id=r.id AND g.doctor_id=:viewer AND g.grant_status='ACTIVE'
                AND g.expires_at>clock_timestamp() AND g.version_number>=dv.version_number AND g.granted_at>=f.available_at)))
          AS document_count
      FROM medical_records r JOIN medical_record_categories c ON c.id=r.category_id
      JOIN medical_record_versions v ON v.medical_record_id=r.id
      LEFT JOIN appointments a ON a.id=r.appointment_id LEFT JOIN doctor_profiles d ON d.user_id=r.author_doctor_id
      """;
  private final JdbcTemplate db;
  private final org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate named;
  private final MedicalRecordAuthorization authorization;
  private final MedicalAudit audit;
  private final ObjectMapper json;

  MedicalRecords(JdbcTemplate db,MedicalRecordAuthorization authorization,MedicalAudit audit,ObjectMapper json) {
    this.db = db;
    named = new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(db);
    this.authorization = authorization;
    this.audit = audit;
    this.json = json;
  }

  List<Category> categories(boolean includeInactive) {
    return db.query("""
        SELECT * FROM medical_record_categories WHERE active OR ? ORDER BY category_name,id
        """,(r,i) -> new Category(id(r,"id"),r.getString("category_code"),r.getString("category_name"),
        r.getString("description"),r.getBoolean("active")),includeInactive);
  }

  UUID category(UUID id) {
    return db.query("SELECT id FROM medical_record_categories WHERE id=? AND active",(r,i) -> r.getObject(1,UUID.class),id)
        .stream().findFirst().orElseThrow(() -> MedicalErrors.invalid("Select an active medical record category."));
  }

  UUID clinicalCategory(String code) {
    return db.query("SELECT id FROM medical_record_categories WHERE category_code=? AND active",(r,i) -> r.getObject(1,UUID.class),code)
        .stream().findFirst().orElseThrow(() -> MedicalErrors.conflict("This clinical category is currently unavailable."));
  }

  @Transactional
  public RecordDetail create(Actor actor,RecordInput input) {
    authorization.patient(actor,"RECORD_CREATE");
    if (input.supplementTo()!=null) {
      var original = authorization.view(actor,input.supplementTo(),"SUPPLEMENT_RECORD");
      if (!original.owner() || !original.head().source().equals("DOCTOR_CREATED") || original.head().state()!=State.ACTIVE)
        throw MedicalErrors.invalid("Choose one of your finalized clinical records to supplement.");
    }
    var record = createHead(actor,actor.id(),null,category(input.categoryId()),input.title().strip(),
        optional(input.description()),input.recordDate(),State.ACTIVE,null);
    if (input.supplementTo()!=null) {
      db.update("UPDATE medical_records SET supplemented_record_id=? WHERE id=?",input.supplementTo(),record);
      audit.success(actor.id(),actor.id(),input.supplementTo(),null,"RECORD_SUPPLEMENTED","PATIENT_SUPPLEMENT");
    }
    return detail(actor,record);
  }

  UUID createHead(Actor actor,UUID patient,UUID appointment,UUID category,String title,String description,LocalDate date,
      State state,JsonNode content) {
    var record = UUID.randomUUID();
    var doctor = appointment==null ? null : actor.id();
    db.update("""
        INSERT INTO medical_records(id,patient_id,created_by_user_id,author_doctor_id,appointment_id,category_id,
          title,description,record_date,source_type,record_status,current_version_number)
        VALUES (?,?,?,?,?,?,?,?,?,?,?,1)
        """,record,patient,actor.id(),doctor,appointment,category,title,description,date,
        doctor==null ? "PATIENT_UPLOADED" : "DOCTOR_CREATED",state.name());
    insertVersion(actor,record,1,title,description,date,state,content,"Initial record");
    audit.success(actor.id(),patient,record,null,"RECORD_CREATED",doctor==null ? "PATIENT_RECORD" : "CONSULTATION_RECORD");
    return record;
  }

  @Transactional
  public RecordDetail update(Actor actor,UUID record,RecordUpdate input) {
    var head = authorization.patientWrite(actor,record);
    if (head.state()!=State.ACTIVE) throw MedicalErrors.conflict("Only active records can be changed.");
    advance(actor,head,input.expectedVersion(),input.title().strip(),optional(input.description()),input.recordDate(),
        State.ACTIVE,null,input.changeReason());
    return detail(actor,record);
  }

  @Transactional
  public RecordDetail archive(Actor actor,UUID record,Change input) {
    var head = authorization.patientWrite(actor,record);
    if (head.state()!=State.ACTIVE) throw MedicalErrors.conflict("Only active records can be archived.");
    var old = version(record,head.version());
    advance(actor,head,input.expectedVersion(),old.title(),old.description(),old.recordDate(),
        State.ARCHIVED,null,input.changeReason());
    audit.success(actor.id(),head.patient(),record,null,"RECORD_ARCHIVED","PATIENT_RECORD");
    return detail(actor,record);
  }

  UUID advance(Actor actor,Head head,int expected,String title,String description,LocalDate date,State state,
      JsonNode content,String reason) {
    if (head.version()!=expected) throw MedicalErrors.conflict("This record changed. Reload the current version before saving.");
    int next = expected+1;
    var version = insertVersion(actor,head.id(),next,title,description,date,state,content,reason.strip());
    if (db.update("""
        UPDATE medical_records SET current_version_number=?,title=?,description=?,record_date=?,record_status=?,updated_at=now()
        WHERE id=? AND current_version_number=?
        """,next,title,description,date,state.name(),head.id(),expected)!=1)
      throw MedicalErrors.conflict("This record changed. Reload the current version before saving.");
    audit.success(actor.id(),head.patient(),head.id(),null,"VERSION_CREATED","RECORD_CHANGE");
    return version;
  }

  private UUID insertVersion(Actor actor,UUID record,int number,String title,String description,LocalDate date,State state,
      JsonNode content,String reason) {
    return db.queryForObject("""
        INSERT INTO medical_record_versions(medical_record_id,version_number,title_snapshot,description_snapshot,
          record_date_snapshot,record_status_snapshot,clinical_content_snapshot,created_by_user_id,change_reason)
        VALUES (?,?,?,?,?,?,CAST(? AS jsonb),?,?) RETURNING id
        """,UUID.class,record,number,title,description,date,state.name(),content==null ? null : content.toString(),actor.id(),reason);
  }

  RecordDetail detail(Actor actor,UUID record) {
    var permit = authorization.view(actor,record,"RECORD_VIEW");
    var card = card(permit,actor.id());
    var version = version(record,card.versionNumber());
    var docs = documents(permit);
    audit.success(actor.id(),permit.head().patient(),record,null,"RECORD_VIEWED","RECORD_DETAIL");
    boolean editable = permit.owner() && permit.head().source().equals("PATIENT_UPLOADED") && card.status()==State.ACTIVE;
    return new RecordDetail(card,version,docs,editable,permit.canDownload(),editable || permit.author() && card.status()==State.DRAFT);
  }

  RecordCard card(Permit permit,UUID viewer) {
    var params = new org.springframework.jdbc.core.namedparam.MapSqlParameterSource()
        .addValue("viewer",permit.direct() ? null : viewer,Types.OTHER).addValue("record",permit.head().id())
        .addValue("version",permit.visibleVersion());
    return named.query(CARDS+" WHERE r.id=:record AND v.version_number=:version",params,MedicalRecords::card).getFirst();
  }

  Page<RecordCard> patientList(Actor actor,Search search,int page,int size) {
    authorization.patient(actor,"RECORD_LIST");
    if (search.from()!=null && search.until()!=null && search.until().isBefore(search.from()))
      throw MedicalErrors.invalid("The end date must be on or after the start date.");
    var params = new org.springframework.jdbc.core.namedparam.MapSqlParameterSource()
        .addValue("viewer",null,Types.OTHER).addValue("patient",actor.id()).addValue("title",optional(search.title()))
        .addValue("category",search.categoryId(),Types.OTHER).addValue("from",search.from(),Types.DATE)
        .addValue("until",search.until(),Types.DATE).addValue("appointment",search.appointmentId(),Types.OTHER)
        .addValue("archived",search.archived()).addValue("limit",size+1).addValue("offset",(long)page*size);
    var results = named.query(CARDS+"""
        WHERE r.patient_id=:patient AND v.version_number=r.current_version_number AND r.record_status<>'DRAFT'
          AND (:archived OR r.record_status<>'ARCHIVED')
          AND (CAST(:category AS uuid) IS NULL OR r.category_id=:category)
          AND (CAST(:appointment AS uuid) IS NULL OR r.appointment_id=:appointment)
          AND (CAST(:from AS date) IS NULL OR r.record_date>=:from)
          AND (CAST(:until AS date) IS NULL OR r.record_date<=:until)
          AND strpos(lower(r.title),lower(:title))>0
        ORDER BY r.record_date DESC,r.id LIMIT :limit OFFSET :offset
        """,params,MedicalRecords::card);
    return page(results,page,size);
  }

  Page<RecordCard> shared(Actor doctor,UUID patient,int page,int size) {
    authorization.verifiedDoctor(doctor,"SHARED_RECORD_LIST");
    var params = new org.springframework.jdbc.core.namedparam.MapSqlParameterSource()
        .addValue("viewer",doctor.id()).addValue("patient",patient,Types.OTHER)
        .addValue("limit",size+1).addValue("offset",(long)page*size);
    return page(named.query(CARDS+"""
        WHERE r.record_status='ACTIVE' AND (CAST(:patient AS uuid) IS NULL OR r.patient_id=:patient)
          AND v.version_number=(SELECT max(g.version_number) FROM medical_record_access_grants g
            WHERE g.medical_record_id=r.id AND g.doctor_id=:viewer AND g.grant_status='ACTIVE' AND g.expires_at>clock_timestamp())
        ORDER BY v.record_date_snapshot DESC,r.id LIMIT :limit OFFSET :offset
        """,params,MedicalRecords::card),page,size);
  }

  Page<RecordCard> issuedPrescriptions(Actor actor,UUID category,int page,int size) {
    authorization.patient(actor,"PRESCRIPTION_LIST");
    var params = new org.springframework.jdbc.core.namedparam.MapSqlParameterSource()
        .addValue("viewer",null,Types.OTHER).addValue("category",category).addValue("patient",actor.id())
        .addValue("limit",size+1).addValue("offset",(long)page*size);
    return page(named.query(CARDS+"""
        JOIN prescriptions rx ON rx.medical_record_id=r.id
        WHERE r.patient_id=:patient AND r.category_id=:category AND r.record_status='ACTIVE'
          AND v.version_number=r.current_version_number AND rx.prescription_status='ISSUED'
        ORDER BY v.record_date_snapshot DESC,r.id LIMIT :limit OFFSET :offset
        """,params,MedicalRecords::card),page,size);
  }

  Page<Version> versions(Actor actor,UUID record,int page,int size) {
    var permit = authorization.view(actor,record,"VERSION_HISTORY");
    var versions = db.query("""
        SELECT * FROM medical_record_versions WHERE medical_record_id=? AND version_number<=?
          AND (? OR record_status_snapshot<>'DRAFT') ORDER BY version_number DESC LIMIT ? OFFSET ?
        """,this::version,record,permit.visibleVersion(),permit.author(),size+1,(long)page*size);
    audit.success(actor.id(),permit.head().patient(),record,null,"VERSIONS_VIEWED","VERSION_HISTORY");
    return page(versions,page,size);
  }

  Version version(UUID record,int number) {
    return db.query("SELECT * FROM medical_record_versions WHERE medical_record_id=? AND version_number=?",
        this::version,record,number).getFirst();
  }

  List<Document> documents(Permit permit) {
    return db.query("""
        SELECT f.*,v.version_number FROM medical_record_documents f JOIN medical_record_versions v ON v.id=f.medical_record_version_id
        WHERE v.medical_record_id=? AND v.version_number<=?
          AND (f.document_status='AVAILABLE' OR (? AND f.uploaded_by_user_id=?))
        ORDER BY f.created_at DESC,f.id LIMIT 100
        """,(r,i) -> {
          int version = r.getInt("version_number");
          var availableAt = time(r,"available_at");
          return permit.canReadDocument(version,availableAt,false)
              ? document(r,permit.canReadDocument(version,availableAt,true)) : null;
        },
        permit.head().id(),permit.visibleVersion(),permit.direct(),permit.owner() ? permit.head().patient() : permit.head().doctor())
        .stream().filter(Objects::nonNull).toList();
  }

  Map<String,Object> patientSummary(Actor actor) {
    authorization.patient(actor,"RECORD_SUMMARY");
    return db.queryForMap("""
        SELECT
          (SELECT count(*) FROM medical_records WHERE patient_id=? AND record_status='ACTIVE') AS records,
          (SELECT count(*) FROM medical_records r JOIN medical_record_categories c ON c.id=r.category_id
            WHERE r.patient_id=? AND r.record_status='ACTIVE' AND c.category_code='CONSULTATION_NOTE') AS consultations,
          (SELECT count(*) FROM prescriptions WHERE patient_id=? AND prescription_status='ISSUED') AS prescriptions,
          (SELECT count(DISTINCT medical_record_id) FROM medical_record_access_grants WHERE patient_id=? AND grant_status='ACTIVE'
            AND expires_at>clock_timestamp()) AS shared,
          (SELECT count(*) FROM medical_record_access_requests WHERE patient_id=? AND request_status='PENDING') AS pending_requests
        """,actor.id(),actor.id(),actor.id(),actor.id(),actor.id());
  }

  private static RecordCard card(ResultSet r,int row) throws SQLException {
    return new RecordCard(id(r,"id"),id(r,"category_id"),r.getString("category_code"),r.getString("category_name"),
        r.getString("title_snapshot"),r.getString("description_snapshot"),r.getObject("record_date_snapshot",LocalDate.class),
        r.getString("source_type"),State.valueOf(r.getString("record_status_snapshot")),r.getInt("version_number"),
        id(r,"appointment_id"),r.getString("appointment_reference"),r.getString("doctor_name"),
        r.getLong("document_count"),id(r,"supplemented_record_id"));
  }

  private Version version(ResultSet r,int row) throws SQLException {
    var content = r.getString("clinical_content_snapshot");
    try {
      return new Version(id(r,"id"),r.getInt("version_number"),r.getString("title_snapshot"),r.getString("description_snapshot"),
          r.getObject("record_date_snapshot",LocalDate.class),State.valueOf(r.getString("record_status_snapshot")),
          content==null ? null : json.readTree(content),id(r,"created_by_user_id"),r.getString("change_reason"),time(r,"created_at"));
    } catch (JsonProcessingException e) {
      throw new SQLException("Stored medical record version cannot be read.");
    }
  }

  static Document document(ResultSet r) throws SQLException {
    return document(r,true);
  }

  private static Document document(ResultSet r,boolean canDownload) throws SQLException {
    var status = DocumentState.valueOf(r.getString("document_status"));
    return new Document(id(r,"id"),r.getString("safe_display_filename"),r.getString("content_type"),r.getLong("file_size"),
        r.getString("checksum"),status,r.getString("scan_status"),r.getString("failure_code"),
        time(r,"created_at"),status==DocumentState.AVAILABLE && canDownload);
  }
}
