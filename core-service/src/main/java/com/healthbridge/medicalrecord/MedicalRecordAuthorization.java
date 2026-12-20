package com.healthbridge.medicalrecord;

import static com.healthbridge.medicalrecord.MedicalAudit.*;
import static com.healthbridge.medicalrecord.MedicalModels.*;
import java.sql.*;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
class MedicalRecordAuthorization {
  record Head(UUID id,UUID patient,UUID doctor,UUID appointment,UUID category,State state,int version,String source) {}
  record Permission(int version,OffsetDateTime grantedAt,Scope scope) {}
  record Permit(Head head,boolean owner,boolean author,List<Permission> permissions) {
    boolean direct() { return owner || author; }
    int visibleVersion() { return direct() ? head.version() : permissions.stream().mapToInt(Permission::version).max().orElseThrow(); }
    boolean canDownload() { return direct() || permissions.stream().anyMatch(p -> p.scope()==Scope.DOWNLOAD); }
    boolean canReadDocument(int version,OffsetDateTime availableAt,boolean download) {
      return direct() || availableAt!=null && permissions.stream().anyMatch(p -> version<=p.version()
          && !availableAt.isAfter(p.grantedAt()) && (!download || p.scope()==Scope.DOWNLOAD));
    }
  }

  private final JdbcTemplate db;
  private final MedicalAudit audit;

  MedicalRecordAuthorization(JdbcTemplate db,MedicalAudit audit) { this.db = db; this.audit = audit; }

  void patient(Actor actor,String purpose) {
    if (actor.role()==Role.PATIENT) return;
    audit.denied(actor,null,null,null,purpose);
    throw MedicalErrors.forbidden();
  }

  void verifiedDoctor(Actor actor,String purpose) {
    if (actor.role()==Role.DOCTOR && Boolean.TRUE.equals(db.queryForObject("""
        SELECT EXISTS (SELECT 1 FROM doctor_profiles WHERE user_id=? AND verification_status='APPROVED')
        """,Boolean.class,actor.id()))) return;
    audit.denied(actor,null,null,null,purpose);
    throw MedicalErrors.forbidden();
  }

  Permit view(Actor actor,UUID record,String purpose) {
    var head = find(record,false);
    if (head.isEmpty()) throw denied(actor,null,null,purpose);
    var row = head.get();
    if (actor.role()==Role.PATIENT && actor.id().equals(row.patient()) && row.state()!=State.DRAFT)
      return new Permit(row,true,false,List.of());
    if (actor.role()==Role.DOCTOR) {
      verifiedDoctor(actor,purpose);
      if (actor.id().equals(row.doctor())) return new Permit(row,false,true,List.of());
      if (row.state()==State.ACTIVE) {
        var grants = db.query("""
            SELECT version_number,granted_at,access_scope FROM medical_record_access_grants
            WHERE medical_record_id=? AND doctor_id=? AND grant_status='ACTIVE' AND expires_at>clock_timestamp()
            """,(r,i) -> new Permission(r.getInt(1),time(r,"granted_at"),Scope.valueOf(r.getString(3))),record,actor.id());
        if (!grants.isEmpty()) return new Permit(row,false,false,grants);
      }
    }
    throw denied(actor,row,null,purpose);
  }

  Head patientWrite(Actor actor,UUID record) {
    patient(actor,"PATIENT_RECORD_WRITE");
    var head = find(record,true).orElseThrow(() -> denied(actor,null,null,"PATIENT_RECORD_WRITE"));
    if (!actor.id().equals(head.patient()) || !head.source().equals("PATIENT_UPLOADED"))
      throw denied(actor,head,null,"PATIENT_RECORD_WRITE");
    return head;
  }

  Head authorizedAttachment(Actor actor,UUID record) {
    var permit = view(actor,record,"DOCUMENT_UPLOAD");
    if (permit.owner() && permit.head().source().equals("PATIENT_UPLOADED") && permit.head().state()==State.ACTIVE
        || permit.author() && permit.head().state()==State.DRAFT) {
      // Lock only for metadata enrollment. Upload takes place after the transaction commits.
      var current = find(record,true).orElseThrow(MedicalErrors::denied);
      if (current.state()==permit.head().state()) return current;
    }
    throw denied(actor,permit.head(),null,"DOCUMENT_UPLOAD");
  }

  Appointment appointment(Actor doctor,UUID appointment,boolean forWrite) {
    verifiedDoctor(doctor,"APPOINTMENT_RECORDS");
    return db.query("""
        SELECT a.id,a.patient_id,a.doctor_id,a.reference,a.status,(a.starts_at AT TIME ZONE 'UTC')::date AS record_date,
          p.full_name FROM appointments a JOIN patient_profiles p ON p.user_id=a.patient_id
        WHERE a.id=? AND a.doctor_id=?
        """+(forWrite ? " FOR SHARE OF a" : ""),
        (r,i) -> new Appointment(id(r,"id"),id(r,"patient_id"),r.getString("full_name"),id(r,"doctor_id"),
        r.getString("reference"),r.getString("status"),r.getObject("record_date",LocalDate.class)),
        appointment,doctor.id()).stream().findFirst().orElseThrow(() -> denied(doctor,null,null,"APPOINTMENT_RECORDS"));
  }

  Optional<Head> find(UUID record,boolean lock) {
    // Writers serialize here while independent denial audits can still reference the record.
    return db.query("SELECT * FROM medical_records WHERE id=?"+(lock ? " FOR NO KEY UPDATE" : ""),
        MedicalRecordAuthorization::head,record).stream().findFirst();
  }

  RuntimeException denied(Actor actor,Head head,UUID document,String purpose) {
    audit.denied(actor,head==null ? null : head.patient(),head==null ? null : head.id(),document,purpose);
    return MedicalErrors.denied();
  }

  private static Head head(ResultSet r,int row) throws SQLException {
    return new Head(id(r,"id"),id(r,"patient_id"),id(r,"author_doctor_id"),id(r,"appointment_id"),id(r,"category_id"),
        State.valueOf(r.getString("record_status")),r.getInt("current_version_number"),r.getString("source_type"));
  }
}
