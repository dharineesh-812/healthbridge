package com.healthbridge.appointment;

import java.time.Clock;
import com.healthbridge.infrastructure.ScheduledLeases;
import java.util.UUID;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.*;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.scheduling.annotation.*;
import org.springframework.stereotype.Component;

@Configuration
class AppointmentScheduling {
  @Bean
  Clock appointmentClock() { return Clock.systemUTC(); }
}

@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "healthbridge.appointments.scheduling-enabled", matchIfMissing = true)
class AppointmentJobScheduling {}

@Component
class AppointmentJobs {
  private final AppointmentRepository records;
  private final SlotService slots;
  private final AppointmentService appointments;
  private final ScheduledLeases leases;

  AppointmentJobs(AppointmentRepository records, SlotService slots, AppointmentService appointments,ScheduledLeases leases) {
    this.records = records;
    this.slots = slots;
    this.appointments = appointments;
    this.leases = leases;
  }

  @Scheduled(fixedDelayString = "${healthbridge.appointments.generation-interval-ms:60000}", initialDelay = 5000)
  void generateScheduled() { leases.run("appointment-slots",300,this::generate); }

  public int generate() {
    int changed = 0;
    for (var doctor : records.jdbc().queryForList("""
        SELECT doctor_id FROM discoverable_affiliations
        UNION SELECT doctor_id FROM appointment_slots WHERE starts_at>? AND status IN ('AVAILABLE','RESERVED_FOR_WAITLIST')
        ORDER BY doctor_id
        """, UUID.class, slots.now())) {
      try {
        changed += slots.generate(doctor);
      } catch (TransientDataAccessException e) {
        LoggerFactory.getLogger(getClass()).warn("Slot generation deferred after database contention for doctor {}", doctor);
      }
    }
    return changed;
  }

  @Scheduled(fixedDelayString = "${healthbridge.appointments.expiration-interval-ms:15000}")
  void expireScheduled() { leases.run("appointment-expiration",180,this::expire); }

  public void expire() {
    for (var slot : records.jdbc().queryForList("""
        SELECT slot_id FROM waitlist_entries WHERE status='OFFERED' AND offer_expires_at<=?
        ORDER BY offer_expires_at,slot_id LIMIT 250
        """, UUID.class, slots.now())) appointments.expire(slot);
    records.jdbc().update("""
        DELETE FROM idempotency_records WHERE id IN (SELECT id FROM idempotency_records WHERE expires_at<=?
        ORDER BY expires_at LIMIT 250 FOR UPDATE SKIP LOCKED)
        """, slots.now());
  }
}
