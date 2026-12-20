package com.healthbridge.medicalrecord;

import static com.healthbridge.medicalrecord.MedicalModels.*;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.*;
import org.springframework.web.context.request.*;

@Component
class MedicalAudit {
  private static final String CORRELATION = MedicalAudit.class.getName()+".correlation";
  private final JdbcTemplate db;

  MedicalAudit(JdbcTemplate db) { this.db = db; }

  void success(UUID actor,UUID patient,UUID record,UUID document,String action,String purpose) {
    append(actor,patient,record,document,action,"SUCCESS",purpose);
  }

  @Transactional(propagation=Propagation.REQUIRES_NEW)
  public void denied(Actor actor,UUID patient,UUID record,UUID document,String purpose) {
    append(actor.id(),patient,record,document,"ACCESS_DENIED","DENIED",purpose);
  }

  @Transactional(propagation=Propagation.REQUIRES_NEW)
  public void failed(UUID actor,UUID patient,UUID record,UUID document,String action,String purpose) {
    append(actor,patient,record,document,action,"FAILED",purpose);
  }

  Page<AuditEvent> history(UUID patient,UUID record,int page,int size) {
    return page(db.query("""
        SELECT e.*,COALESCE(d.full_name,p.full_name) AS actor_name
        FROM medical_record_audit_events e LEFT JOIN doctor_profiles d ON d.user_id=e.actor_user_id
        LEFT JOIN patient_profiles p ON p.user_id=e.actor_user_id
        WHERE e.patient_id=? AND (CAST(? AS uuid) IS NULL OR e.medical_record_id=?)
        ORDER BY occurred_at DESC,id DESC LIMIT ? OFFSET ?
        """,MedicalAudit::map,patient,record,record,size+1,(long)page*size),page,size);
  }

  private void append(UUID actor,UUID patient,UUID record,UUID document,String action,String outcome,String purpose) {
    db.update("""
        INSERT INTO medical_record_audit_events(actor_user_id,patient_id,medical_record_id,document_id,
          event_type,event_outcome,purpose,correlation_id) VALUES (?,?,?,?,?,?,?,?)
        """,actor,patient,record,document,action,outcome,purpose,correlation());
  }

  static UUID id(ResultSet row,String name) throws SQLException { return row.getObject(name,UUID.class); }
  static OffsetDateTime time(ResultSet row,String name) throws SQLException { return row.getObject(name,OffsetDateTime.class); }

  private static AuditEvent map(ResultSet r,int row) throws SQLException {
    return new AuditEvent(id(r,"id"),id(r,"actor_user_id"),r.getString("actor_name"),id(r,"medical_record_id"),
        id(r,"document_id"),r.getString("event_type"),r.getString("event_outcome"),r.getString("purpose"),
        id(r,"correlation_id"),time(r,"occurred_at"));
  }

  static UUID correlation() {
    var attributes = RequestContextHolder.getRequestAttributes();
    if (attributes==null) return UUID.randomUUID();
    var id = (UUID)attributes.getAttribute(CORRELATION,RequestAttributes.SCOPE_REQUEST);
    if (id==null) {
      id = UUID.randomUUID();
      attributes.setAttribute(CORRELATION,id,RequestAttributes.SCOPE_REQUEST);
    }
    return id;
  }
}
