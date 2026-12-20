package com.healthbridge.appointment;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;

final class AppointmentModels {
  private AppointmentModels() {}

  enum SlotStatus { AVAILABLE, BOOKED, BLOCKED, RESERVED_FOR_WAITLIST }
  enum Status { CONFIRMED, CHECKED_IN, COMPLETED, CANCELLED, NO_SHOW }
  enum Mode { IN_PERSON, VIDEO }
  enum QueueStatus { WAITING, OFFERED, ACCEPTED, EXPIRED, CANCELLED }
  enum Operation { BOOK, ACCEPT_OFFER }

  record Slot(UUID id, UUID doctorId, UUID affiliationId, UUID scheduleId,
              OffsetDateTime startsAt, OffsetDateTime endsAt, SlotStatus status,
              OffsetDateTime createdAt, OffsetDateTime updatedAt) {}
  record Appointment(UUID id, String reference, UUID patientId, UUID doctorId, UUID affiliationId,
                     UUID slotId, OffsetDateTime startsAt, OffsetDateTime endsAt, Mode mode,
                     BigDecimal fee, String currency, Status status, String patientName,
                     String doctorName, String hospitalName, String hospitalZone,
                     String reason, String cancellationReason, UUID cancellationActor,
                     OffsetDateTime createdAt, OffsetDateTime updatedAt) {}
  record QueueEntry(UUID id, UUID patientId, UUID slotId, QueueStatus status,
                    OffsetDateTime joinedAt, OffsetDateTime offerExpiresAt, OffsetDateTime updatedAt) {}
  record Booking(@NotNull UUID slotId, @NotNull Mode mode, @Size(max = 500) String reason,
                 @JsonInclude(JsonInclude.Include.NON_NULL) UUID policyId,
                 @JsonInclude(JsonInclude.Include.NON_NULL) UUID eligibilityCheckId) {
    Booking(UUID slotId, Mode mode, String reason) { this(slotId,mode,reason,null,null); }
  }
  record Offer(@NotNull Mode mode, @Size(max = 500) String reason) {}
  record Cancellation(@NotBlank @Size(max = 500) String reason) {}
  record Reschedule(@NotNull UUID slotId) {}
  record Provider(BigDecimal fee, String mode) {
    boolean supports(Mode requested) { return mode.equals("BOTH") || mode.equals(requested.name()); }
  }
  record DateRange(LocalDate first, LocalDate last) {
    boolean contains(LocalDate day) { return !day.isBefore(first) && !day.isAfter(last); }
  }
  record SlotTime(UUID scheduleId, OffsetDateTime start, OffsetDateTime end) {}

  record Schedule(UUID id, UUID affiliationId, int weekday, LocalTime start, LocalTime end,
                  int minutes, ZoneId zone, List<DateRange> leave) {
    List<SlotTime> slots(LocalDate day) {
      if (!worksOn(day)) return List.of();
      var slots = new ArrayList<SlotTime>();
      LocalDateTime from = day.atTime(start);
      LocalDateTime until = day.atTime(end);
      for (var next = from.plusMinutes(minutes); !next.isAfter(until); next = from.plusMinutes(minutes)) {
        candidate(from,next).ifPresent(slots::add);
        from = next;
      }
      return slots;
    }

    boolean contains(SlotTime time) {
      var from = time.start().atZoneSameInstant(zone).toLocalDateTime();
      var day = from.toLocalDate();
      var elapsed = Duration.between(day.atTime(start), from);
      var next = from.plusMinutes(minutes);
      if (!worksOn(day) || elapsed.isNegative() || elapsed.getNano() != 0
          || elapsed.toSeconds() % (minutes * 60L) != 0 || next.isAfter(day.atTime(end))) return false;
      return candidate(from,next).filter(time::equals).isPresent();
    }

    private boolean worksOn(LocalDate day) {
      return day.getDayOfWeek().getValue() == weekday && leave.stream().noneMatch(r -> r.contains(day));
    }

    private Optional<SlotTime> candidate(LocalDateTime from, LocalDateTime next) {
      var rules = zone.getRules();
      var first = rules.getValidOffsets(from);
      var last = rules.getValidOffsets(next);
      // Skip ambiguous or nonexistent wall times and intervals crossing an offset change.
      if (first.size() != 1 || !first.equals(last)) return Optional.empty();
      return Optional.of(new SlotTime(id, from.atOffset(first.getFirst()).withOffsetSameInstant(ZoneOffset.UTC),
          next.atOffset(last.getFirst()).withOffsetSameInstant(ZoneOffset.UTC)));
    }
  }
}
