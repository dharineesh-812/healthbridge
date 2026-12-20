package com.healthbridge.appointment;

import static com.healthbridge.appointment.AppointmentModels.*;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.healthbridge.insurance.AppointmentInsurance;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.*;
import java.util.*;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Transactional
class AppointmentService {
  enum Role { PATIENT, DOCTOR, ADMIN }
  private final AppointmentRepository records;
  private final SlotService slots;
  private final Waitlist waitlist;
  private final AppointmentInsurance insurance;
  private final ObjectMapper json;
  private final Duration retention;
  private final Duration patientCutoff;
  private final Duration checkInWindow;

  AppointmentService(AppointmentRepository records, SlotService slots, Waitlist waitlist, ObjectMapper json,
      AppointmentInsurance insurance,
      @Value("${healthbridge.appointments.idempotency-retention:P1D}") Duration retention,
      @Value("${healthbridge.appointments.patient-change-cutoff:PT0S}") Duration patientCutoff,
      @Value("${healthbridge.appointments.check-in-window:PT30M}") Duration checkInWindow) {
    if (retention.isZero() || retention.isNegative() || patientCutoff.isNegative() || checkInWindow.isNegative()) {
      throw new IllegalArgumentException("Invalid appointment policy durations");
    }
    this.records = records;
    this.slots = slots;
    this.waitlist = waitlist;
    this.insurance = insurance;
    this.json = json;
    this.retention = retention;
    this.patientCutoff = patientCutoff;
    this.checkInWindow = checkInWindow;
  }

  static ResponseStatusException missing() { return new ResponseStatusException(HttpStatus.NOT_FOUND, "Resource not found."); }
  static ResponseStatusException forbidden() { return new ResponseStatusException(HttpStatus.FORBIDDEN, "This operation is not available to your account."); }
  static ResponseStatusException conflict(String message) { return new ResponseStatusException(HttpStatus.CONFLICT, message); }

  private void beginPatient(UUID patient) {
    records.jdbc().execute("SET LOCAL lock_timeout = '10s'");
    records.lockPatient(patient);
  }

  public Appointment book(UUID patient, String key, Booking request) {
    beginPatient(patient);
    return idempotent(patient, Operation.BOOK, key, request, () -> {
      var slot = slots.lock(slots.find(request.slotId()));
      var now = slots.now();
      var provider = bookable(slot, SlotStatus.AVAILABLE, request.mode(), now);
      var result = create(patient, slot, request.mode(), request.reason(), provider, now);
      insurance.attach(result.id(),patient,request.policyId(),request.eligibilityCheckId(),slot.affiliationId(),
          request.mode().name(),provider.fee(),slot.startsAt(),now);
      return result;
    });
  }

  public Appointment accept(UUID patient, UUID entryId, String key, Offer request) {
    beginPatient(patient);
    return idempotent(patient, Operation.ACCEPT_OFFER, key, List.of(entryId, request), () -> {
      var entry = ownEntry(patient, entryId);
      var slot = slots.lock(slots.find(entry.slotId()));
      entry = ownEntry(patient, entryId);
      var now = slots.now();
      if (entry.status() != QueueStatus.OFFERED || !entry.offerExpiresAt().isAfter(now)) {
        throw conflict("This waiting list offer is no longer available.");
      }
      var provider = bookable(slot, SlotStatus.RESERVED_FOR_WAITLIST, request.mode(), now);
      var result = create(patient, slot, request.mode(), request.reason(), provider, now);
      waitlist.update(entryId, QueueStatus.ACCEPTED, now);
      return result;
    });
  }

  private Appointment idempotent(UUID patient, Operation operation, String key, Object payload, Supplier<Appointment> action) {
    var now = slots.now();
    var fingerprint = fingerprint(payload);
    var existing = records.jdbc().queryForList("""
        SELECT request_fingerprint,status,response::text AS response,(expires_at<=?) AS expired FROM idempotency_records
        WHERE user_id=? AND operation=? AND request_key=? FOR UPDATE
        """, now, patient, operation.name(), key);
    if (!existing.isEmpty() && !Boolean.TRUE.equals(existing.getFirst().get("expired"))) {
      var saved = existing.getFirst();
      if (!fingerprint.equals(saved.get("request_fingerprint"))) throw conflict("This idempotency key belongs to a different request.");
      if (!"SUCCEEDED".equals(saved.get("status"))) throw conflict("This booking is still being processed.");
      try {
        return json.readValue((String) saved.get("response"), Appointment.class);
      } catch (JsonProcessingException e) {
        throw new IllegalStateException("Cannot read saved appointment response", e);
      }
    }
    if (!existing.isEmpty()) records.jdbc().update("DELETE FROM idempotency_records WHERE user_id=? AND operation=? AND request_key=?",
        patient, operation.name(), key);
    records.jdbc().update("""
        INSERT INTO idempotency_records(user_id,operation,request_key,request_fingerprint,status,created_at,expires_at)
        VALUES (?,?,?,?,'PROCESSING',?,?)
        """, patient, operation.name(), key, fingerprint, now, now.plus(retention));
    var result = action.get();
    records.jdbc().update("""
        UPDATE idempotency_records SET status='SUCCEEDED',appointment_id=?,response=CAST(? AS jsonb)
        WHERE user_id=? AND operation=? AND request_key=?
        """, result.id(), encode(result), patient, operation.name(), key);
    return result;
  }

  private String fingerprint(Object payload) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(payload)));
    } catch (JsonProcessingException | NoSuchAlgorithmException e) {
      throw new IllegalStateException("Cannot encode booking fingerprint", e);
    }
  }

  private String encode(Appointment appointment) {
    try {
      return json.writeValueAsString(appointment);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("Cannot encode appointment response", e);
    }
  }

  private Provider bookable(Slot slot, SlotStatus expected, Mode mode, OffsetDateTime now) {
    if (slot.status() != expected || !slots.eligible(slot, now)) {
      throw conflict("The selected slot is no longer available.");
    }
    var provider = records.provider(slot.affiliationId()).orElseThrow(() -> conflict("The provider is unavailable."));
    if (!provider.supports(mode)) throw conflict("The provider does not offer the selected consultation mode.");
    return provider;
  }

  private Appointment create(UUID patient, Slot slot, Mode mode, String reason, Provider provider, OffsetDateTime now) {
    requireNoOverlap(patient, slot, null);
    UUID id = UUID.randomUUID();
    records.jdbc().update("""
        INSERT INTO appointments(id,reference,patient_id,doctor_id,affiliation_id,slot_id,starts_at,ends_at,
          mode,fee,currency,reason,status,created_at,updated_at)
        VALUES (?,?,?,?,?,?,?,?,?,?,'INR',?,'CONFIRMED',?,?)
        """, id, "HB-" + id, patient, slot.doctorId(), slot.affiliationId(), slot.id(), slot.startsAt(),
        slot.endsAt(), mode.name(), provider.fee(), reason, now, now);
    records.slotStatus(slot.id(), SlotStatus.BOOKED, now);
    // A patient may book directly after their pending queue entry was bypassed as ineligible.
    records.jdbc().update("UPDATE waitlist_entries SET status='CANCELLED',updated_at=? WHERE patient_id=? AND slot_id=? AND status='WAITING'",
        now, patient, slot.id());
    var result = requireAppointment(id);
    history(null, result, patient, now);
    notifyParticipants(result, "BOOKING", "Appointment confirmed", "Consultation " + result.reference() + " is confirmed.", now);
    return result;
  }

  public Appointment cancel(UUID actor, Role role, UUID id, Cancellation request) {
    if (role == Role.PATIENT) beginPatient(actor);
    var snapshot = authorized(actor, role, requireAppointment(id));
    records.lockDoctor(snapshot.doctorId());
    records.lockProvider(snapshot.affiliationId());
    var current = authorized(actor, role, requireAppointment(id));
    var slot = records.slot(current.slotId(), true).orElseThrow(AppointmentService::missing);
    records.appointment(id, true).orElseThrow(AppointmentService::missing);
    if (current.status() == Status.CANCELLED) return current;
    var now = slots.now();
    if (current.status() != Status.CONFIRMED || (role == Role.PATIENT && !current.startsAt().isAfter(now.plus(patientCutoff)))
        || (role != Role.PATIENT && !current.endsAt().isAfter(now))) {
      throw conflict("This appointment cannot be cancelled under the current policy.");
    }
    records.jdbc().update("UPDATE appointments SET status='CANCELLED',cancellation_reason=?,cancellation_actor=?,updated_at=? WHERE id=?",
        request.reason(), actor, now, id);
    waitlist.release(slot, slots.eligible(slot, now), now);
    var result = requireAppointment(id);
    history(current, result, actor, now);
    notifyParticipants(result, "CANCELLATION", "Appointment cancelled", "Consultation " + result.reference() + " was cancelled.", now);
    return result;
  }

  public Appointment reschedule(UUID patient, UUID id, Reschedule request) {
    beginPatient(patient);
    var snapshot = authorized(patient, Role.PATIENT, requireAppointment(id));
    records.lockDoctor(snapshot.doctorId());
    records.lockProvider(snapshot.affiliationId());
    var current = requireAppointment(id);
    var candidate = slots.find(request.slotId());
    if (!current.affiliationId().equals(candidate.affiliationId()) || current.slotId().equals(candidate.id())) {
      throw conflict("Choose a different slot for the same doctor and hospital.");
    }
    var locked = records.jdbc().query("SELECT * FROM appointment_slots WHERE id IN (?,?) ORDER BY id FOR UPDATE",
        AppointmentRepository::slot, current.slotId(), candidate.id());
    var old = locked.stream().filter(s -> s.id().equals(current.slotId())).findFirst().orElseThrow(AppointmentService::missing);
    var replacement = locked.stream().filter(s -> s.id().equals(candidate.id())).findFirst().orElseThrow(AppointmentService::missing);
    records.appointment(id, true).orElseThrow(AppointmentService::missing);
    var now = slots.now();
    if (current.status() != Status.CONFIRMED || !current.startsAt().isAfter(now.plus(patientCutoff))) {
      throw conflict("This appointment can no longer be rescheduled.");
    }
    var provider = bookable(replacement, SlotStatus.AVAILABLE, current.mode(), now);
    requireNoOverlap(patient, replacement, id);
    records.slotStatus(replacement.id(), SlotStatus.BOOKED, now);
    records.jdbc().update("UPDATE appointments SET slot_id=?,starts_at=?,ends_at=?,fee=?,updated_at=? WHERE id=?",
        replacement.id(), replacement.startsAt(), replacement.endsAt(), provider.fee(), now, id);
    insurance.reschedule(id,patient,current.affiliationId(),current.mode().name(),provider.fee(),replacement.startsAt(),now);
    records.jdbc().update("UPDATE waitlist_entries SET status='CANCELLED',updated_at=? WHERE patient_id=? AND slot_id=? AND status='WAITING'",
        now, patient, replacement.id());
    waitlist.release(old, slots.eligible(old, now), now);
    var result = requireAppointment(id);
    history(current, result, patient, now);
    notifyParticipants(result, "RESCHEDULING", "Appointment rescheduled", "Consultation " + result.reference() + " has a new time.", now);
    return result;
  }

  public Appointment transition(UUID doctor, UUID id, Status target) {
    authorized(doctor, Role.DOCTOR, requireAppointment(id));
    records.lockDoctor(doctor);
    var current = records.appointment(id, true).orElseThrow(AppointmentService::missing);
    var now = slots.now();
    boolean valid = switch (target) {
      case CHECKED_IN -> current.status() == Status.CONFIRMED
          && !now.isBefore(current.startsAt().minus(checkInWindow)) && now.isBefore(current.endsAt());
      case COMPLETED -> current.status() == Status.CHECKED_IN && !now.isBefore(current.startsAt());
      case NO_SHOW -> current.status() == Status.CONFIRMED && !now.isBefore(current.endsAt());
      default -> false;
    };
    if (!valid) throw conflict("The requested transition is unavailable for this appointment and time.");
    records.jdbc().update("UPDATE appointments SET status=?,updated_at=? WHERE id=?", target.name(), now, id);
    var result = requireAppointment(id);
    history(current, result, doctor, now);
    return result;
  }

  public QueueEntry join(UUID patient, UUID id) {
    beginPatient(patient);
    var slot = slots.lock(slots.find(id));
    var now = slots.now();
    if (!slots.eligible(slot, now) || !Set.of(SlotStatus.BOOKED, SlotStatus.RESERVED_FOR_WAITLIST).contains(slot.status())) {
      throw conflict("Waiting list registration is available for eligible occupied slots.");
    }
    if (Boolean.TRUE.equals(records.jdbc().queryForObject("""
        SELECT EXISTS(SELECT 1 FROM appointments WHERE patient_id=? AND slot_id=? AND status IN ('CONFIRMED','CHECKED_IN'))
        """, Boolean.class, patient, id))) throw conflict("You already hold this slot.");
    records.jdbc().update("""
        INSERT INTO waitlist_entries(patient_id,slot_id,status,joined_at,updated_at) VALUES (?,?,'WAITING',?,?)
        ON CONFLICT (patient_id,slot_id) WHERE status IN ('WAITING','OFFERED') DO NOTHING
        """, patient, id, now, now);
    return records.jdbc().query("SELECT * FROM waitlist_entries WHERE patient_id=? AND slot_id=? AND status IN ('WAITING','OFFERED')",
        AppointmentRepository::entry, patient, id).getFirst();
  }

  public void leave(UUID patient, UUID id) {
    beginPatient(patient);
    var slot = slots.lock(slots.find(ownEntry(patient, id).slotId()));
    var entry = ownEntry(patient, id);
    var now = slots.now();
    if (entry.status() == QueueStatus.OFFERED) {
      waitlist.update(id, QueueStatus.CANCELLED, now);
      waitlist.release(slot, slots.eligible(slot, now), now);
    } else if (entry.status() == QueueStatus.WAITING) {
      waitlist.update(id, QueueStatus.CANCELLED, now);
    }
  }

  public void expire(UUID slotId) {
    var slot = slots.lock(slots.find(slotId));
    var now = slots.now();
    if (slot.status() != SlotStatus.RESERVED_FOR_WAITLIST) return;
    var offers = records.jdbc().query("SELECT * FROM waitlist_entries WHERE slot_id=? AND status='OFFERED' AND offer_expires_at<=?",
        AppointmentRepository::entry, slotId, now);
    if (offers.isEmpty()) return;
    waitlist.expire(offers.getFirst(), now);
    waitlist.release(slot, slots.eligible(slot, now), now);
  }

  private QueueEntry ownEntry(UUID patient, UUID id) {
    return records.entry(id).filter(e -> e.patientId().equals(patient)).orElseThrow(AppointmentService::missing);
  }

  @Transactional(readOnly = true)
  public Appointment detail(UUID actor, Role role, UUID id) { return authorized(actor, role, requireAppointment(id)); }

  private Appointment requireAppointment(UUID id) { return records.appointment(id, false).orElseThrow(AppointmentService::missing); }

  private static Appointment authorized(UUID actor, Role role, Appointment appointment) {
    if ((role == Role.PATIENT && !actor.equals(appointment.patientId()))
        || (role == Role.DOCTOR && !actor.equals(appointment.doctorId()))) throw missing();
    return appointment;
  }

  private void requireNoOverlap(UUID patient, Slot slot, UUID ignored) {
    if (records.overlaps(patient, slot, ignored)) throw conflict("You already have an overlapping appointment.");
  }

  private void history(Appointment previous, Appointment current, UUID actor, OffsetDateTime now) {
    records.jdbc().update("""
        INSERT INTO appointment_status_history(appointment_id,actor_id,previous_status,status,previous_slot_id,slot_id,created_at)
        VALUES (?,?,?,?,?,?,?)
        """, current.id(), actor, previous == null ? null : previous.status().name(), current.status().name(),
        previous == null ? null : previous.slotId(), current.slotId(), now);
  }

  private void notifyParticipants(Appointment appointment, String type, String title, String message, OffsetDateTime now) {
    waitlist.notify(appointment.patientId(), type, title, message, appointment.id(), now);
    waitlist.notify(appointment.doctorId(), type, title, message, appointment.id(), now);
  }
}
