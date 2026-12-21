package com.healthbridge.medicalrecord;

import static com.healthbridge.medicalrecord.MedicalAudit.*;
import static com.healthbridge.medicalrecord.MedicalModels.*;
import com.healthbridge.appointment.InAppNotifications;
import java.sql.*;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class MedicalRecordAccess {
  private static final String REQUESTS = """
      SELECT q.*,v.title AS record_title,d.full_name,h.name AS hospital_name
      FROM medical_record_access_requests q JOIN medical_records v ON v.id=q.requested_record_id
      JOIN doctor_profiles d ON d.user_id=q.requesting_doctor_id JOIN appointments a ON a.id=q.appointment_id
      JOIN doctor_hospital_affiliations f ON f.id=a.affiliation_id JOIN hospitals h ON h.id=f.hospital_id
      """;
  private static final String GRANTS = """
      SELECT g.*,v.title_snapshot AS record_title,d.full_name,
        CASE WHEN g.grant_status='ACTIVE' AND g.expires_at<=clock_timestamp() THEN 'EXPIRED' ELSE g.grant_status END AS status
      FROM medical_record_access_grants g JOIN medical_record_versions v ON v.medical_record_id=g.medical_record_id
        AND v.version_number=g.version_number JOIN doctor_profiles d ON d.user_id=g.doctor_id
      """;

  private final JdbcTemplate db;
  private final MedicalRecordAuthorization authorization;
  private final MedicalAudit audit;
  private final InAppNotifications notifications;
  private final List<Integer> durationDays;

  MedicalRecordAccess(JdbcTemplate db,MedicalRecordAuthorization authorization,MedicalAudit audit,InAppNotifications notifications,
      @Value("${healthbridge.medical.access-duration-days:1,7,30}") List<Integer> durationDays) {
    if (durationDays.isEmpty() || durationDays.stream().anyMatch(days -> days<1 || days>90))
      throw new IllegalArgumentException("Invalid medical access durations");
    this.db = db;
    this.authorization = authorization;
    this.audit = audit;
    this.notifications = notifications;
    this.durationDays = List.copyOf(durationDays);
  }

  List<Integer> durations(Actor actor) {
    authorization.patient(actor,"ACCESS_DURATION");
    return durationDays;
  }

  @Transactional
  public AccessRequest request(Actor actor,UUID record,RequestInput body) {
    var appointment = authorization.appointment(actor,body.appointmentId(),false);
    if (!Set.of("CONFIRMED","CHECKED_IN","COMPLETED").contains(appointment.status()))
      throw MedicalErrors.conflict("This appointment is unavailable for a record access request.");
    var head = authorization.find(record,false).orElseThrow(() -> authorization.denied(actor,null,null,"ACCESS_REQUEST"));
    if (!head.patient().equals(appointment.patientId()) || head.state()!=State.ACTIVE)
      throw authorization.denied(actor,head,null,"ACCESS_REQUEST");
    var request = db.queryForObject("""
        INSERT INTO medical_record_access_requests(patient_id,requesting_doctor_id,appointment_id,requested_record_id,
          requested_scope,access_purpose,request_status) VALUES (?,?,?,?,?,?,'PENDING') RETURNING id
        """,UUID.class,head.patient(),actor.id(),appointment.id(),record,body.scope().name(),body.purpose().strip());
    audit.success(actor.id(),head.patient(),record,null,"ACCESS_REQUESTED",body.scope().name());
    notify(head.patient(),"RECORD_ACCESS_REQUESTED","A clinician requested access","Open Record access to review the request.",request);
    return db.query(REQUESTS+" WHERE q.id=?",(r,i) -> request(r,false),request).getFirst();
  }

  Page<AccessRequest> inbox(Actor actor,int page,int size) {
    authorization.patient(actor,"ACCESS_INBOX");
    return page(db.query(REQUESTS+"""
        WHERE q.patient_id=? ORDER BY q.requested_at DESC,q.id DESC LIMIT ? OFFSET ?
        """,(r,i) -> request(r,true),actor.id(),size+1,(long)page*size),page,size);
  }

  @Transactional
  public Grant approve(Actor actor,UUID id,Approval approval) {
    var request = pending(actor,id);
    if (!durationDays.contains(approval.durationDays())) throw MedicalErrors.invalid("Choose an available access duration.");
    if (request.scope()==Scope.READ && approval.scope()==Scope.DOWNLOAD)
      throw MedicalErrors.invalid("Approve the requested scope or a narrower one.");
    var head = authorization.find(request.recordId(),true).orElseThrow(MedicalErrors::denied);
    if (head.state()!=State.ACTIVE) throw MedicalErrors.conflict("Only an active medical record can be shared.");
    var doctor = db.queryForObject("SELECT requesting_doctor_id FROM medical_record_access_requests WHERE id=?",UUID.class,id);
    boolean eligible = Boolean.TRUE.equals(db.queryForObject("""
        SELECT EXISTS (SELECT 1 FROM appointments a JOIN doctor_profiles d ON d.user_id=a.doctor_id
          JOIN users u ON u.id=d.user_id WHERE a.id=? AND a.status IN ('CONFIRMED','CHECKED_IN','COMPLETED')
          AND d.verification_status='APPROVED' AND u.status='ACTIVE')
        """,Boolean.class,request.appointmentId()));
    if (!eligible) throw MedicalErrors.conflict("This request is no longer tied to an eligible consultation.");
    resolve(id,RequestState.APPROVED);
    var grant = db.queryForObject("""
        INSERT INTO medical_record_access_grants(patient_id,doctor_id,medical_record_id,access_request_id,access_scope,
          access_purpose,version_number,granted_at,expires_at,grant_status)
        VALUES (?,?,?,?,?,?,?,statement_timestamp(),statement_timestamp()+make_interval(days=>?),'ACTIVE') RETURNING id
        """,UUID.class,actor.id(),doctor,head.id(),id,approval.scope().name(),request.purpose(),head.version(),approval.durationDays());
    audit.success(actor.id(),actor.id(),head.id(),null,"ACCESS_APPROVED",approval.scope().name());
    notify(doctor,"RECORD_ACCESS_APPROVED","Medical record access approved","Open Shared records to view the approved access.",grant);
    return db.query(GRANTS+" WHERE g.id=?",MedicalRecordAccess::grant,grant).getFirst();
  }

  @Transactional
  public AccessRequest reject(Actor actor,UUID id) {
    var request = pending(actor,id);
    var doctor = db.queryForObject("SELECT requesting_doctor_id FROM medical_record_access_requests WHERE id=?",UUID.class,id);
    resolve(id,RequestState.REJECTED);
    audit.success(actor.id(),actor.id(),request.recordId(),null,"ACCESS_REJECTED",request.scope().name());
    notify(doctor,"RECORD_ACCESS_REJECTED","Medical record access declined","The patient declined access to a medical record.",id);
    return db.query(REQUESTS+" WHERE q.id=?",(r,i) -> request(r,true),id).getFirst();
  }

  @Transactional
  public Grant revoke(Actor actor,UUID grant) {
    authorization.patient(actor,"ACCESS_REVOCATION");
    var existing = db.query(GRANTS+" WHERE g.id=? AND g.patient_id=? FOR UPDATE OF g",MedicalRecordAccess::grant,grant,actor.id())
        .stream().findFirst().orElseThrow(() -> authorization.denied(actor,null,null,"ACCESS_REVOCATION"));
    if (existing.status()!=GrantState.ACTIVE) return existing;
    var doctor = db.queryForObject("""
        UPDATE medical_record_access_grants SET grant_status='REVOKED',revoked_at=clock_timestamp()
        WHERE id=? RETURNING doctor_id
        """,UUID.class,grant);
    audit.success(actor.id(),actor.id(),existing.recordId(),null,"ACCESS_REVOKED",existing.scope().name());
    notify(doctor,"RECORD_ACCESS_REVOKED","Medical record access revoked","The patient revoked access to a medical record.",grant);
    return db.query(GRANTS+" WHERE g.id=?",MedicalRecordAccess::grant,grant).getFirst();
  }

  Page<Grant> grants(Actor actor,UUID record,int page,int size) {
    authorization.patient(actor,"GRANT_LIST");
    return page(db.query(GRANTS+"""
        WHERE g.patient_id=? AND (CAST(? AS uuid) IS NULL OR g.medical_record_id=?)
        ORDER BY g.granted_at DESC,g.id DESC LIMIT ? OFFSET ?
        """,MedicalRecordAccess::grant,actor.id(),record,record,size+1,(long)page*size),page,size);
  }

  @Scheduled(fixedDelayString="${healthbridge.medical.access-sweep-ms:60000}",initialDelay=30000)
  @Transactional
  public void expire() {
    var expired = db.query("""
        UPDATE medical_record_access_grants SET grant_status='EXPIRED' WHERE id IN (
          SELECT id FROM medical_record_access_grants WHERE grant_status='ACTIVE' AND expires_at<=clock_timestamp()
          ORDER BY expires_at LIMIT 100 FOR UPDATE SKIP LOCKED)
        RETURNING id,patient_id,doctor_id,medical_record_id
        """,(r,i) -> new UUID[] {id(r,"id"),id(r,"patient_id"),id(r,"doctor_id"),id(r,"medical_record_id")});
    for (var row : expired) {
      audit.success(null,row[1],row[3],null,"ACCESS_EXPIRED","TIME_LIMIT");
      notify(row[2],"RECORD_ACCESS_EXPIRED","Medical record access expired","The approved access period has ended.",row[0]);
    }
    var requests = db.query("""
        UPDATE medical_record_access_requests SET request_status='EXPIRED',resolved_at=clock_timestamp()
        WHERE id IN (SELECT id FROM medical_record_access_requests WHERE request_status='PENDING'
          AND requested_at<=clock_timestamp()-interval '7 days' ORDER BY requested_at LIMIT 100 FOR UPDATE SKIP LOCKED)
        RETURNING id,patient_id,requesting_doctor_id,requested_record_id
        """,(r,i) -> new UUID[] {id(r,"id"),id(r,"patient_id"),id(r,"requesting_doctor_id"),id(r,"requested_record_id")});
    for (var row : requests) {
      audit.success(null,row[1],row[3],null,"ACCESS_REQUEST_EXPIRED","TIME_LIMIT");
      notify(row[2],"RECORD_ACCESS_EXPIRED","Medical record request expired","Your pending access request has expired.",row[0]);
    }
  }

  private AccessRequest pending(Actor actor,UUID id) {
    authorization.patient(actor,"ACCESS_DECISION");
    var request = db.query(REQUESTS+" WHERE q.id=? AND q.patient_id=? FOR UPDATE OF q",(r,i) -> request(r,true),id,actor.id())
        .stream().findFirst().orElseThrow(() -> authorization.denied(actor,null,null,"ACCESS_DECISION"));
    if (request.status()!=RequestState.PENDING || !request.requestedAt().isAfter(OffsetDateTime.now().minusDays(7)))
      throw MedicalErrors.conflict("This access request is no longer pending.");
    return request;
  }

  private void resolve(UUID id,RequestState state) {
    db.update("UPDATE medical_record_access_requests SET request_status=?,resolved_at=clock_timestamp() WHERE id=?",state.name(),id);
  }

  private void notify(UUID user,String type,String title,String message,UUID reference) {
    notifications.add(user,type,title,message,reference,OffsetDateTime.now(ZoneOffset.UTC));
  }

  private static AccessRequest request(ResultSet r,boolean revealTitle) throws SQLException {
    return new AccessRequest(id(r,"id"),id(r,"requested_record_id"),revealTitle ? r.getString("record_title") : null,
        id(r,"appointment_id"),r.getString("hospital_name"),r.getString("full_name"),
        Scope.valueOf(r.getString("requested_scope")),r.getString("access_purpose"),
        RequestState.valueOf(r.getString("request_status")),time(r,"requested_at"),time(r,"resolved_at"));
  }

  private static Grant grant(ResultSet r,int row) throws SQLException {
    return new Grant(id(r,"id"),id(r,"medical_record_id"),r.getString("record_title"),r.getString("full_name"),
        Scope.valueOf(r.getString("access_scope")),r.getInt("version_number"),GrantState.valueOf(r.getString("status")),
        time(r,"expires_at"),time(r,"revoked_at"));
  }
}
