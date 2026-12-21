package com.healthbridge.appointment;

import static com.healthbridge.appointment.AppointmentModels.*;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class AppointmentRepository {
  static final String APPOINTMENT_VIEW = """
      SELECT a.*, p.full_name AS patient_name, d.full_name AS doctor_name,
             h.name AS hospital_name, h.zone AS hospital_zone
      FROM appointments a JOIN patient_profiles p ON p.user_id=a.patient_id
      JOIN doctor_profiles d ON d.user_id=a.doctor_id
      JOIN doctor_hospital_affiliations f ON f.id=a.affiliation_id
      JOIN hospitals h ON h.id=f.hospital_id
      """;
  private final JdbcTemplate db;

  AppointmentRepository(JdbcTemplate db) { this.db = db; }

  JdbcTemplate jdbc() { return db; }

  void lockPatient(UUID patient) {
    if (db.queryForList("SELECT id FROM users WHERE id=? AND status='ACTIVE' AND role='PATIENT' FOR NO KEY UPDATE",
        UUID.class, patient).isEmpty()) throw AppointmentService.forbidden();
  }

  void lockDoctor(UUID doctor) {
    db.queryForList("SELECT user_id FROM doctor_profiles WHERE user_id=? FOR NO KEY UPDATE", UUID.class, doctor);
    db.queryForList("SELECT id FROM users WHERE id=? FOR SHARE", UUID.class, doctor);
  }

  void lockProvider(UUID affiliation) {
    db.queryForList("""
        SELECT h.id FROM hospitals h JOIN doctor_hospital_affiliations a ON a.hospital_id=h.id
        WHERE a.id=? FOR SHARE OF h
        """, UUID.class, affiliation);
    db.queryForList("SELECT id FROM doctor_hospital_affiliations WHERE id=? FOR SHARE", UUID.class, affiliation);
  }

  Optional<Provider> provider(UUID affiliation) {
    return db.query("SELECT fee,mode FROM discoverable_affiliations WHERE affiliation_id=?",
        (r, i) -> new Provider(r.getBigDecimal("fee"), r.getString("mode")), affiliation).stream().findFirst();
  }

  List<Schedule> schedules(UUID doctor, UUID schedule) {
    var rows = db.query("""
        SELECT s.*, v.schedule_zone FROM doctor_schedules s
        JOIN discoverable_affiliations v ON v.affiliation_id=s.affiliation_id
        WHERE s.active AND v.doctor_id=? AND (CAST(? AS uuid) IS NULL OR s.id=?) ORDER BY s.id
        """, (r,i) -> new Schedule(id(r,"id"), id(r,"affiliation_id"), r.getInt("weekday"),
          r.getObject("start_time",LocalTime.class), r.getObject("end_time",LocalTime.class),
          r.getInt("duration_minutes"), ZoneId.of(r.getString("schedule_zone")), new ArrayList<>()),
        doctor, schedule, schedule);
    for (var row : rows) {
      row.leave().addAll(db.query("SELECT from_date,to_date FROM doctor_schedule_exceptions WHERE schedule_id=? OR doctor_id=?",
          (r,i) -> new DateRange(r.getObject(1,LocalDate.class), r.getObject(2,LocalDate.class)), row.id(), doctor));
    }
    return rows;
  }

  Optional<Slot> slot(UUID id, boolean lock) {
    return db.query("SELECT * FROM appointment_slots WHERE id=?" + (lock ? " FOR UPDATE" : ""),
        AppointmentRepository::slot, id).stream().findFirst();
  }

  static Slot slot(ResultSet r, int i) throws SQLException {
    return new Slot(id(r,"id"), id(r,"doctor_id"), id(r,"affiliation_id"), id(r,"schedule_id"),
        time(r,"starts_at"), time(r,"ends_at"), SlotStatus.valueOf(r.getString("status")),
        time(r,"created_at"), time(r,"updated_at"));
  }

  void slotStatus(UUID id, SlotStatus status, OffsetDateTime now) {
    db.update("UPDATE appointment_slots SET status=?,updated_at=? WHERE id=?", status.name(), now, id);
  }

  boolean overlaps(UUID patient, Slot slot, UUID ignored) {
    return Boolean.TRUE.equals(db.queryForObject("""
        SELECT EXISTS (SELECT 1 FROM appointments WHERE patient_id=?
        AND status IN ('CONFIRMED','CHECKED_IN') AND id IS DISTINCT FROM CAST(? AS uuid)
        AND tstzrange(starts_at,ends_at,'[)') && tstzrange(?,?, '[)'))
        """, Boolean.class, patient, ignored, slot.startsAt(), slot.endsAt()));
  }

  Optional<Appointment> appointment(UUID id, boolean lock) {
    return db.query(APPOINTMENT_VIEW + " WHERE a.id=?" + (lock ? " FOR UPDATE OF a" : ""),
        AppointmentRepository::appointment, id).stream().findFirst();
  }

  static Appointment appointment(ResultSet r, int i) throws SQLException {
    return new Appointment(id(r,"id"), r.getString("reference"), id(r,"patient_id"), id(r,"doctor_id"),
        id(r,"affiliation_id"), id(r,"slot_id"), time(r,"starts_at"), time(r,"ends_at"),
        Mode.valueOf(r.getString("mode")), r.getBigDecimal("fee"), r.getString("currency"),
        Status.valueOf(r.getString("status")), r.getString("patient_name"), r.getString("doctor_name"),
        r.getString("hospital_name"), r.getString("hospital_zone"), r.getString("reason"),
        r.getString("cancellation_reason"), id(r,"cancellation_actor"), time(r,"created_at"), time(r,"updated_at"));
  }

  Optional<QueueEntry> entry(UUID id) {
    return db.query("SELECT * FROM waitlist_entries WHERE id=?", AppointmentRepository::entry, id)
        .stream().findFirst();
  }

  static QueueEntry entry(ResultSet r, int i) throws SQLException {
    return new QueueEntry(id(r,"id"), id(r,"patient_id"), id(r,"slot_id"),
        QueueStatus.valueOf(r.getString("status")), time(r,"joined_at"), time(r,"offer_expires_at"), time(r,"updated_at"));
  }

  static UUID id(ResultSet r, String column) throws SQLException { return r.getObject(column, UUID.class); }
  static OffsetDateTime time(ResultSet r, String column) throws SQLException { return r.getObject(column, OffsetDateTime.class); }
}
