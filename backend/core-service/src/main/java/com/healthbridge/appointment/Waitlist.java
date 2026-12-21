package com.healthbridge.appointment;

import static com.healthbridge.appointment.AppointmentModels.*;

import java.time.*;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Called inside a transaction holding the slot lock. */
@Component
class Waitlist {
  private final AppointmentRepository records;
  private final Duration offerWindow;
  private final InAppNotifications notifications;

  Waitlist(AppointmentRepository records, InAppNotifications notifications,
      @Value("${healthbridge.appointments.offer-window:PT10M}") Duration offerWindow) {
    if (offerWindow.isNegative() || offerWindow.isZero()) throw new IllegalArgumentException("Offer window must be positive");
    this.records = records;
    this.notifications = notifications;
    this.offerWindow = offerWindow;
  }

  void release(Slot slot, boolean eligible, OffsetDateTime now) {
    if (!eligible) {
      for (var entry : records.jdbc().query("SELECT * FROM waitlist_entries WHERE slot_id=? AND status='OFFERED'",
          AppointmentRepository::entry, slot.id())) expire(entry, now);
      records.jdbc().update("UPDATE waitlist_entries SET status='CANCELLED',updated_at=? WHERE slot_id=? AND status='WAITING'",
          now, slot.id());
      records.slotStatus(slot.id(), SlotStatus.BLOCKED, now);
      return;
    }
    var queue = records.jdbc().query("""
        SELECT w.* FROM waitlist_entries w JOIN users u ON u.id=w.patient_id
        WHERE w.slot_id=? AND w.status='WAITING' AND u.status='ACTIVE'
        ORDER BY w.joined_at,w.id
        """, AppointmentRepository::entry, slot.id());
    for (var entry : queue) {
      if (records.overlaps(entry.patientId(), slot, null)) continue;
      var expiry = now.plus(offerWindow);
      if (expiry.isAfter(slot.startsAt())) expiry = slot.startsAt();
      records.jdbc().update("UPDATE waitlist_entries SET status='OFFERED',offer_expires_at=?,updated_at=? WHERE id=?",
          expiry, now, entry.id());
      records.slotStatus(slot.id(), SlotStatus.RESERVED_FOR_WAITLIST, now);
      notify(entry.patientId(), "WAITLIST_OFFER", "A consultation slot is available",
          "Open your waiting list to review and accept the offer before it expires.", entry.id(), now);
      return;
    }
    records.slotStatus(slot.id(), SlotStatus.AVAILABLE, now);
  }

  void expire(QueueEntry entry, OffsetDateTime now) {
    update(entry.id(), QueueStatus.EXPIRED, now);
    notify(entry.patientId(), "WAITLIST_EXPIRATION", "Waiting list offer expired",
        "The offer for your requested consultation slot has ended.", entry.id(), now);
  }

  void update(UUID id, QueueStatus state, OffsetDateTime now) {
    records.jdbc().update("UPDATE waitlist_entries SET status=?,updated_at=? WHERE id=?", state.name(), now, id);
  }

  void notify(UUID recipient, String kind, String title, String message, UUID resource, OffsetDateTime now) {
    notifications.add(recipient,kind,title,message,resource,now);
  }
}
