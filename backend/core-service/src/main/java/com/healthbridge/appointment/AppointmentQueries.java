package com.healthbridge.appointment;

import static com.healthbridge.appointment.AppointmentModels.*;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.*;
import org.springframework.jdbc.core.namedparam.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
class AppointmentQueries {
  private final NamedParameterJdbcTemplate db;
  private final SlotService slots;

  AppointmentQueries(NamedParameterJdbcTemplate db, SlotService slots) {
    this.db = db;
    this.slots = slots;
  }

  enum Group { UPCOMING, COMPLETED, CANCELLED, PAST, TODAY }
  record Page<T>(List<T> items, int page, int size, boolean hasNext) {}
  record Dashboard(Page<Appointment> appointments, Map<String,Long> counts) {}
  record Notification(UUID id, String type, String title, String message, UUID resourceId,
                      boolean read, OffsetDateTime createdAt) {}
  record WaitlistItem(UUID id, UUID slotId, QueueStatus status, OffsetDateTime joinedAt,
                      OffsetDateTime offerExpiresAt, OffsetDateTime startsAt, String doctorName,
                      String hospitalName, String hospitalZone, String mode) {}

  public Page<Appointment> list(UUID patient, UUID doctor, UUID hospital, LocalDate date,
      Group group, Status status, int page, int size) {
    var clauses = new ArrayList<String>();
    var args = paging(page, size);
    if (patient != null) { clauses.add("a.patient_id=:patient"); args.addValue("patient", patient); }
    if (doctor != null) { clauses.add("a.doctor_id=:doctor"); args.addValue("doctor", doctor); }
    if (hospital != null) { clauses.add("h.id=:hospital"); args.addValue("hospital", hospital); }
    if (date != null) {
      clauses.add("CAST(a.starts_at AT TIME ZONE h.zone AS date)=:day");
      args.addValue("day", date);
    }
    if (status != null) { clauses.add("a.status=:status"); args.addValue("status", status.name()); }
    if (group != null) {
      clauses.add(switch (group) {
        case UPCOMING -> "a.status IN ('CONFIRMED','CHECKED_IN') AND a.ends_at>:now";
        case COMPLETED -> "a.status IN ('COMPLETED','NO_SHOW') OR (a.status IN ('CONFIRMED','CHECKED_IN') AND a.ends_at<=:now)";
        case CANCELLED -> "a.status='CANCELLED'";
        case PAST -> "a.ends_at<=:now";
        case TODAY -> "CAST(a.starts_at AT TIME ZONE h.zone AS date)=CAST(CAST(:now AS timestamptz) AT TIME ZONE h.zone AS date)";
      });
      args.addValue("now", slots.now());
    }
    String where = clauses.isEmpty() ? "" : " WHERE (" + String.join(") AND (", clauses) + ")";
    String order = group == Group.UPCOMING || group == Group.TODAY ? "a.starts_at,a.id" : "a.starts_at DESC,a.id";
    return page(db.query(AppointmentRepository.APPOINTMENT_VIEW + where + " ORDER BY " + order + " LIMIT :limit OFFSET :offset",
        args, AppointmentRepository::appointment), page, size);
  }

  public Dashboard dashboard(UUID hospital, LocalDate date, Status status, int page, int size) {
    var counts = new LinkedHashMap<String,Long>();
    counts.put("TOTAL", 0L);
    for (var state : Status.values()) counts.put(state.name(), 0L);
    for (var row : db.queryForList("SELECT status,count(*) AS total FROM appointments GROUP BY status", Map.of())) {
      long total = ((Number) row.get("total")).longValue();
      counts.put((String)row.get("status"), total);
      counts.merge("TOTAL", total, Long::sum);
    }
    return new Dashboard(list(null, null, hospital, date, null, status, page, size), counts);
  }

  public Page<WaitlistItem> waiting(UUID patient, int page, int size) {
    return page(db.query("""
        SELECT w.*,s.starts_at,d.full_name AS doctor_name,h.name AS hospital_name,h.zone,a.mode
        FROM waitlist_entries w JOIN appointment_slots s ON s.id=w.slot_id
        JOIN doctor_profiles d ON d.user_id=s.doctor_id
        JOIN doctor_hospital_affiliations a ON a.id=s.affiliation_id JOIN hospitals h ON h.id=a.hospital_id
        WHERE w.patient_id=:patient ORDER BY w.joined_at DESC,w.id LIMIT :limit OFFSET :offset
        """, paging(page,size).addValue("patient",patient), (r,i) -> new WaitlistItem(
        AppointmentRepository.id(r,"id"), AppointmentRepository.id(r,"slot_id"),
        QueueStatus.valueOf(r.getString("status")), AppointmentRepository.time(r,"joined_at"),
        AppointmentRepository.time(r,"offer_expires_at"), AppointmentRepository.time(r,"starts_at"),
        r.getString("doctor_name"),r.getString("hospital_name"),r.getString("zone"),r.getString("mode"))), page, size);
  }

  public Page<Notification> notifications(UUID user, int page, int size) {
    return page(db.query("""
        SELECT * FROM notifications WHERE recipient_id=:user ORDER BY created_at DESC,id LIMIT :limit OFFSET :offset
        """, paging(page,size).addValue("user",user), (r,i) -> new Notification(AppointmentRepository.id(r,"id"),
        r.getString("type"),r.getString("title"),r.getString("message"),AppointmentRepository.id(r,"resource_id"),
        r.getBoolean("is_read"),AppointmentRepository.time(r,"created_at"))), page, size);
  }

  public long unread(UUID user) {
    return db.queryForObject("SELECT count(*) FROM notifications WHERE recipient_id=:user AND NOT is_read", Map.of("user",user), Long.class);
  }

  @Transactional
  public void read(UUID user, UUID id) {
    if (db.update("UPDATE notifications SET is_read=true WHERE id=:id AND recipient_id=:user",Map.of("id",id,"user",user)) == 0) {
      throw AppointmentService.missing();
    }
  }

  private static MapSqlParameterSource paging(int page, int size) {
    return new MapSqlParameterSource().addValue("limit", size+1).addValue("offset", (long) page*size);
  }

  private static <T> Page<T> page(List<T> rows, int page, int size) {
    return new Page<>(rows.subList(0, Math.min(size, rows.size())), page, size, rows.size() > size);
  }
}
