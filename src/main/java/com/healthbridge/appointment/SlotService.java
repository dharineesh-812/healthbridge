package com.healthbridge.appointment;

import static com.healthbridge.appointment.AppointmentModels.*;
import static com.healthbridge.appointment.AppointmentService.*;

import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class SlotService {
  private final AppointmentRepository records;
  private final Waitlist waitlist;
  private final Clock clock;
  private final int days;

  SlotService(AppointmentRepository records, Waitlist waitlist, Clock clock,
      @Value("${healthbridge.appointments.window-days:30}") int days) {
    if (days < 1 || days > 90) throw new IllegalArgumentException("Slot window must be 1–90 days");
    this.records = records;
    this.waitlist = waitlist;
    this.clock = clock;
    this.days = days;
  }

  OffsetDateTime now() { return OffsetDateTime.now(clock).withOffsetSameInstant(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS); }

  Slot find(UUID id) { return records.slot(id, false).orElseThrow(AppointmentService::missing); }

  Slot lock(Slot snapshot) {
    records.lockDoctor(snapshot.doctorId());
    records.lockProvider(snapshot.affiliationId());
    return records.slot(snapshot.id(), true).orElseThrow(AppointmentService::missing);
  }

  boolean eligible(Slot slot, OffsetDateTime now) {
    if (!slot.startsAt().isAfter(now)) return false;
    return records.schedules(slot.doctorId(), slot.scheduleId()).stream()
        .anyMatch(s -> s.contains(time(slot)));
  }

  static SlotTime time(Slot slot) { return new SlotTime(slot.scheduleId(), slot.startsAt(), slot.endsAt()); }

  record Availability(UUID affiliationId, String doctorName, String specialties, String hospitalName,
                      String hospitalZone, java.math.BigDecimal fee, String currency, String mode, List<Slot> slots) {}
  record ConsultationDate(LocalDate date, int available, int occupied) {}
  record SlotCalendar(String hospitalZone, List<ConsultationDate> dates) {}

  @Transactional(readOnly = true)
  public SlotCalendar calendar(UUID affiliation) {
    var provider = visibleAffiliation(affiliation);
    var zone = ZoneId.of((String) provider.get("hospital_zone"));
    var schedules = schedules((UUID) provider.get("doctor_id"));
    var now = now();
    var horizon = now.atZoneSameInstant(zone).toLocalDate().plusDays(days + 2L).atStartOfDay(zone).toOffsetDateTime();
    var days = new TreeMap<LocalDate, ConsultationDate>();
    for (var slot : records.jdbc().query("""
        SELECT * FROM appointment_slots WHERE affiliation_id=? AND starts_at>? AND starts_at<? AND status<>'BLOCKED'
        ORDER BY starts_at,id
        """, AppointmentRepository::slot, affiliation, now, horizon)) {
      var schedule = schedules.get(slot.scheduleId());
      if (schedule == null || !schedule.contains(time(slot))) continue;
      var day = slot.startsAt().atZoneSameInstant(zone).toLocalDate();
      boolean open = slot.status() == SlotStatus.AVAILABLE;
      var previous = days.getOrDefault(day, new ConsultationDate(day, 0, 0));
      days.put(day, new ConsultationDate(day, previous.available() + (open ? 1 : 0), previous.occupied() + (open ? 0 : 1)));
    }
    return new SlotCalendar(zone.getId(), List.copyOf(days.values()));
  }

  @Transactional(readOnly = true)
  public Availability available(UUID affiliation, LocalDate date, int page, int size) {
    var provider = visibleAffiliation(affiliation);
    var zone = ZoneId.of((String) provider.get("hospital_zone"));
    var now = now();
    var today = now.atZoneSameInstant(zone).toLocalDate();
    if (date.isBefore(today) || date.isAfter(today.plusDays(days + 1L))) {
      return availability(affiliation, provider, zone, List.of());
    }
    var from = date.atStartOfDay(zone).toOffsetDateTime();
    var until = date.plusDays(1).atStartOfDay(zone).toOffsetDateTime();
    var doctor = (UUID) provider.get("doctor_id");
    var schedules = schedules(doctor);
    var result = records.jdbc().query("""
        SELECT * FROM appointment_slots WHERE affiliation_id=? AND starts_at>=? AND starts_at<? AND starts_at>?
        ORDER BY starts_at,id LIMIT ? OFFSET ?
        """, AppointmentRepository::slot, affiliation, from, until, now, size, (long)page * size).stream()
        .map(slot -> publicSlot(slot, schedules.get(slot.scheduleId()))).toList();
    return availability(affiliation, provider, zone, result);
  }

  private static Availability availability(UUID affiliation, Map<String,Object> provider, ZoneId zone, List<Slot> slots) {
    return new Availability(affiliation, (String)provider.get("doctor_name"), (String)provider.get("specialties"),
        (String)provider.get("hospital_name"), zone.getId(), (java.math.BigDecimal)provider.get("fee"),
        "INR", (String)provider.get("mode"), slots);
  }

  @Transactional(readOnly = true)
  public Slot detail(UUID id) {
    var slot = find(id);
    if (records.provider(slot.affiliationId()).isEmpty() || !slot.startsAt().isAfter(now())) throw missing();
    var schedule = records.schedules(slot.doctorId(), slot.scheduleId()).stream().findFirst().orElse(null);
    return publicSlot(slot, schedule);
  }

  private static Slot publicSlot(Slot slot, Schedule schedule) {
    if (slot.status() == SlotStatus.BOOKED || (schedule != null && schedule.contains(time(slot)))) return slot;
    return new Slot(slot.id(), slot.doctorId(), slot.affiliationId(), slot.scheduleId(),
        slot.startsAt(), slot.endsAt(), SlotStatus.BLOCKED, slot.createdAt(), slot.updatedAt());
  }

  private Map<UUID,Schedule> schedules(UUID doctor) {
    var byId = new HashMap<UUID,Schedule>();
    for (var schedule : records.schedules(doctor, null)) byId.put(schedule.id(), schedule);
    return byId;
  }

  private Map<String,Object> visibleAffiliation(UUID affiliation) {
    return records.jdbc().queryForList("SELECT * FROM discoverable_affiliations WHERE affiliation_id=?", affiliation)
        .stream().findFirst().orElseThrow(AppointmentService::missing);
  }

  @Transactional
  public int generate(UUID doctor) {
    records.lockDoctor(doctor);
    for (UUID affiliation : records.jdbc().queryForList("SELECT id FROM doctor_hospital_affiliations WHERE doctor_id=? ORDER BY id",
        UUID.class, doctor)) records.lockProvider(affiliation);
    var now = now();
    var desired = new LinkedHashMap<SlotTime, Schedule>();
    for (var schedule : records.schedules(doctor, null)) {
      var first = now.atZoneSameInstant(schedule.zone()).toLocalDate();
      for (int i = 0; i < days; i++) {
        for (var slot : schedule.slots(first.plusDays(i))) {
          if (slot.start().isAfter(now)) desired.put(slot, schedule);
        }
      }
    }
    var existing = records.jdbc().query("""
        SELECT * FROM appointment_slots WHERE doctor_id=? AND starts_at>?
        ORDER BY id FOR UPDATE
        """, AppointmentRepository::slot, doctor, now);
    var retained = new HashMap<SlotTime, Slot>();
    var occupied = new TreeMap<OffsetDateTime, OffsetDateTime>();
    for (var slot : existing) {
      var time = time(slot);
      retained.put(time, slot);
      if (slot.status() == SlotStatus.BOOKED || (desired.containsKey(time) && slot.status() != SlotStatus.BLOCKED)) {
        occupied.put(time.start(), time.end());
      } else if (slot.status() != SlotStatus.BLOCKED) {
        waitlist.release(slot, false, now);
      }
    }
    int changed = 0;
    for (var candidate : desired.entrySet()) {
      var time = candidate.getKey();
      var slot = retained.get(time);
      if (slot != null && slot.status() != SlotStatus.BLOCKED) continue;
      var previous = occupied.lowerEntry(time.end());
      if (previous != null && previous.getValue().isAfter(time.start())) continue;
      if (slot == null) {
        records.jdbc().update("""
            INSERT INTO appointment_slots(doctor_id,affiliation_id,schedule_id,starts_at,ends_at,status,created_at,updated_at)
            VALUES (?,?,?,?,?,'AVAILABLE',?,?)
            """, doctor, candidate.getValue().affiliationId(), time.scheduleId(), time.start(), time.end(), now, now);
      } else {
        records.slotStatus(slot.id(), SlotStatus.AVAILABLE, now);
      }
      occupied.put(time.start(), time.end());
      changed++;
    }
    return changed;
  }
}
