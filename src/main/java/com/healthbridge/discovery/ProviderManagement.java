package com.healthbridge.discovery;

import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Transactional
class ProviderManagement {
  record Hospital(
      @NotBlank @Size(max = 160) String name,
      @NotBlank @Size(max = 120) String city,
      @NotBlank @Size(max = 240) String address,
      @NotBlank String zone,
      @Size(max = 80) String hospitalType,
      @Size(max = 1000) String description,
      @Size(max = 32) String contactPhone,
      @Email @Size(max = 254) String contactEmail,
      @DecimalMin("-90") @DecimalMax("90") BigDecimal latitude,
      @DecimalMin("-180") @DecimalMax("180") BigDecimal longitude) {}

  record Specialty(
      @NotBlank @Size(max = 120) String name,
      boolean active,
      @Size(max = 50) List<@NotBlank @Size(max = 80) String> keywords) {}

  record Professional(
      @NotNull @Size(max = 1000) String bio,
      @Size(max = 500) String qualifications,
      @NotNull @Size(max = 200) String languages,
      @NotBlank String zone,
      @NotEmpty @Size(max = 15) List<@NotNull UUID> specializations) {}

  record Affiliation(
      @NotNull UUID hospitalId,
      @NotNull @DecimalMin("0") @Digits(integer = 10, fraction = 2) BigDecimal fee,
      @NotNull @Pattern(regexp = "IN_PERSON|VIDEO|BOTH") String mode,
      boolean active) {}

  record Schedule(
      @NotNull UUID affiliationId,
      @Min(1) @Max(7) int weekday,
      @NotNull LocalTime start,
      @NotNull LocalTime end,
      @Min(1) @Max(1440) int duration) {}

  record Leave(UUID scheduleId, @NotNull LocalDate fromDate, @NotNull LocalDate toDate) {}

  final JdbcTemplate db;

  ProviderManagement(JdbcTemplate db) {
    this.db = db;
  }

  static ResponseStatusException invalid(String msg) {
    return new ResponseStatusException(HttpStatus.BAD_REQUEST, msg);
  }

  static void changed(int n) {
    if (n == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
  }

  static void zone(String name) {
    if (!ZoneId.getAvailableZoneIds().contains(name)) throw invalid("Choose an IANA time zone");
  }

  void doctor(UUID id) {
    if (db.queryForList(
            "select user_id from doctor_profiles where user_id=? and verification_status='APPROVED'"
                + " for update",
            id)
        .isEmpty())
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Doctor approval required");
  }

  public UUID hospital(UUID id, Hospital h) {
    zone(h.zone());
    if ((h.latitude() == null) != (h.longitude() == null)) throw invalid("Supply both coordinates");
    if (id == null)
      id =
          db.queryForObject(
              "insert into hospitals(name,city,address,zone) values(?,?,?,?) returning id",
              UUID.class,
              h.name(),
              h.city(),
              h.address(),
              h.zone());
    else
      changed(
          db.update(
              "update hospitals set name=?,city=?,address=?,zone=?,verification_status='PENDING'"
                  + " where id=?",
              h.name(),
              h.city(),
              h.address(),
              h.zone(),
              id));
    db.update(
        "update hospitals set"
            + " hospital_type=?,description=?,contact_phone=?,contact_email=?,latitude=?,longitude=?"
            + " where id=?",
        Objects.requireNonNullElse(h.hospitalType(), "General"),
        Objects.requireNonNullElse(h.description(), ""),
        h.contactPhone(),
        h.contactEmail(),
        h.latitude(),
        h.longitude(),
        id);
    return id;
  }

  public UUID specialty(UUID id, Specialty s) {
    if (id == null)
      id =
          db.queryForObject(
              "insert into specializations(name,active) values(?,?) returning id",
              UUID.class,
              s.name(),
              s.active());
    else
      changed(
          db.update(
              "update specializations set name=?,active=? where id=?", s.name(), s.active(), id));
    db.update("delete from specialization_keywords where specialization_id=?", id);
    if (s.keywords() != null)
      for (String term : s.keywords())
        db.update(
            "insert into specialization_keywords values(?,?) on conflict do nothing",
            term.strip().toLowerCase(Locale.ROOT),
            id);
    return id;
  }

  public void review(String type, UUID id, String status) {
    if (!Set.of("APPROVED", "REJECTED").contains(status))
      throw invalid("Choose an approval decision");
    String table =
        switch (type) {
          case "hospitals" -> "hospitals";
          case "affiliations" -> "doctor_hospital_affiliations";
          default -> throw invalid("Unknown resource");
        };
    changed(db.update("update " + table + " set verification_status=? where id=?", status, id));
  }

  public void review(UUID actor, String type, UUID id, String status) {
    review(type, id, status);
    db.update(
        "insert into provider_review_history(actor,hospital_id,affiliation_id,decision)"
            + " values(?,?,?,?)",
        actor,
        type.equals("hospitals") ? id : null,
        type.equals("affiliations") ? id : null,
        status);
  }

  public void professional(UUID id, Professional p) {
    doctor(id);
    zone(p.zone());
    if (Boolean.TRUE.equals(
        db.queryForObject(
            "select exists(select 1 from doctor_schedules s join doctor_hospital_affiliations a on"
                + " a.id=s.affiliation_id join doctor_profiles d on d.user_id=a.doctor_id where"
                + " d.user_id=? and s.active and d.schedule_zone<>?)",
            Boolean.class,
            id,
            p.zone()))) throw invalid("Remove recurring schedules before changing their time zone");
    Set<UUID> previous =
        new HashSet<>(
            db.queryForList(
                "select specialization_id from doctor_specializations where doctor_id=?",
                UUID.class,
                id));
    var selected = new LinkedHashSet<>(p.specializations());
    if (db.queryForList(
            "select id from specializations where active and id=?", selected.iterator().next())
        .isEmpty()) throw invalid("Choose an active specialty");
    db.update(
        "update doctor_profiles set bio=?,languages=?,schedule_zone=?,specialization=(select name"
            + " from specializations where id=?),verification_status=case when ? then 'PENDING'"
            + " else verification_status end where user_id=?",
        p.bio(),
        p.languages(),
        p.zone(),
        selected.iterator().next(),
        !previous.equals(selected),
        id);
    db.update("delete from doctor_specializations where doctor_id=?", id);
    if (p.qualifications() != null)
      db.update(
          "update doctor_profiles set verification_status=case when qualifications<>? then"
              + " 'PENDING' else verification_status end, qualifications=? where user_id=?",
          p.qualifications(), p.qualifications(), id);
    for (UUID sid : selected)
      changed(
          db.update(
              "insert into doctor_specializations select ?,id from specializations where id=? and"
                  + " active",
              id,
              sid));
  }

  public UUID affiliate(UUID doctor, UUID id, Affiliation a) {
    doctor(doctor);
    if ((id == null || a.active()) && db.queryForList(
            "select id from hospitals where id=? and active and verification_status='APPROVED'",
            a.hospitalId())
        .isEmpty()) throw invalid("Choose a verified active hospital");
    if (id == null)
      return db.queryForObject(
          "insert into doctor_hospital_affiliations(doctor_id,hospital_id,fee,mode,active)"
              + " values(?,?,?,?,?) returning id",
          UUID.class,
          doctor,
          a.hospitalId(),
          a.fee(),
          a.mode(),
          a.active());
    changed(
        db.update(
            "update doctor_hospital_affiliations set"
                + " fee=?,mode=?,active=?,verification_status='PENDING' where id=? and doctor_id=?"
                + " and hospital_id=?",
            a.fee(),
            a.mode(),
            a.active(),
            id,
            doctor,
            a.hospitalId()));
    return id;
  }

  public UUID schedule(UUID doctor, UUID id, Schedule s) {
    doctor(doctor);
    if (s.end().isBefore(s.start())
        || Duration.between(s.start(), s.end()).toMinutes() < s.duration())
      throw invalid("Duration must fit within the schedule");
    if (db.queryForList(
            "select affiliation_id from discoverable_affiliations where doctor_id=? and"
                + " affiliation_id=?",
            doctor,
            s.affiliationId())
        .isEmpty()) throw invalid("Choose a verified affiliation");
    if (Boolean.TRUE.equals(
        db.queryForObject(
            "select exists(select 1 from doctor_schedules s join doctor_hospital_affiliations a on"
                + " a.id=s.affiliation_id where a.doctor_id=? and s.weekday=? and s.start_time<?"
                + " and s.end_time>? and s.active and s.id is distinct from cast(? as uuid))",
            Boolean.class,
            doctor,
            s.weekday(),
            s.end(),
            s.start(),
            id)))
      throw new ResponseStatusException(
          HttpStatus.CONFLICT, "Schedule overlaps an existing window");
    if (id == null)
      return db.queryForObject(
          "insert into"
              + " doctor_schedules(affiliation_id,weekday,start_time,end_time,duration_minutes)"
              + " values(?,?,?,?,?) returning id",
          UUID.class,
          s.affiliationId(),
          s.weekday(),
          s.start(),
          s.end(),
          s.duration());
    changed(
        db.update(
            "update doctor_schedules set weekday=?,start_time=?,end_time=?,duration_minutes=? where"
                + " id=? and affiliation_id=? and active",
            s.weekday(),
            s.start(),
            s.end(),
            s.duration(),
            id,
            s.affiliationId()));
    return id;
  }

  public UUID leave(UUID doctor, Leave l) {
    doctor(doctor);
    if (l.toDate().isBefore(l.fromDate())) throw invalid("End date precedes start date");
    if (l.scheduleId() == null) {
      return db.queryForObject(
          "insert into doctor_schedule_exceptions(doctor_id,from_date,to_date) values(?,?,?) returning id",
          UUID.class, doctor, l.fromDate(), l.toDate());
    }
    var rows =
        db.queryForList(
            "insert into doctor_schedule_exceptions(schedule_id,from_date,to_date) select s.id,?,?"
                + " from doctor_schedules s join doctor_hospital_affiliations a on"
                + " a.id=s.affiliation_id where s.id=? and a.doctor_id=? and s.active returning id",
            UUID.class,
            l.fromDate(),
            l.toDate(),
            l.scheduleId(),
            doctor);
    changed(rows.size());
    return rows.get(0);
  }

  public void remove(UUID doctor, String type, UUID id) {
    doctor(doctor);
    int n =
        type.equals("schedules")
            ? db.update(
                "update doctor_schedules s set active=false from doctor_hospital_affiliations a where"
                    + " s.affiliation_id=a.id and a.doctor_id=? and s.id=? and s.active",
                doctor,
                id)
            : db.update(
                """
                delete from doctor_schedule_exceptions e where e.id=? and (e.doctor_id=? or exists (
                  select 1 from doctor_schedules s join doctor_hospital_affiliations a on a.id=s.affiliation_id
                  where s.id=e.schedule_id and a.doctor_id=?))
                """,
                id,
                doctor,
                doctor);
    changed(n);
  }

  public Map<String, Object> workspace(UUID id) {
    doctor(id);
    return Map.of(
        "affiliations",
        db.queryForList(
            "select a.*,h.name hospital_name from doctor_hospital_affiliations a join hospitals h"
                + " on h.id=a.hospital_id where doctor_id=? order by h.name",
            id),
        "schedules",
        db.queryForList(
            "select s.* from doctor_schedules s join doctor_hospital_affiliations a on"
                + " a.id=s.affiliation_id where a.doctor_id=? and s.active order by weekday,start_time",
            id),
        "exceptions",
        db.queryForList(
            "select e.* from doctor_schedule_exceptions e left join doctor_schedules s on"
                + " s.id=e.schedule_id left join doctor_hospital_affiliations a on a.id=s.affiliation_id"
                + " where e.doctor_id=? or (a.doctor_id=? and s.active) order by from_date",
            id,
            id),
        "specializations",
        db.queryForList(
            "select specialization_id from doctor_specializations where doctor_id=?",
            UUID.class,
            id));
  }
}
