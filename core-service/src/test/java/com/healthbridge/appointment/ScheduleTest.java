package com.healthbridge.appointment;

import static org.junit.jupiter.api.Assertions.*;
import static com.healthbridge.appointment.AppointmentModels.*;

import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;

class ScheduleTest {
  @Test void producesOnlyFullSlotsAndHonorsLeave() {
    var monday = LocalDate.of(2030, 1, 7);
    var schedule = new Schedule(UUID.randomUUID(), UUID.randomUUID(), 1, LocalTime.of(9,0),
        LocalTime.of(10,20), 30, ZoneId.of("Asia/Kolkata"), List.of(new DateRange(monday.plusWeeks(1),monday.plusWeeks(2))));
    var slots = schedule.slots(monday);
    assertEquals(2, slots.size());
    assertEquals(OffsetDateTime.parse("2030-01-07T03:30:00Z"), slots.getFirst().start());
    assertTrue(slots.stream().allMatch(schedule::contains));
    assertTrue(schedule.slots(monday.plusDays(1)).isEmpty());
    assertTrue(schedule.slots(monday.plusWeeks(1)).isEmpty());
    assertTrue(schedule.slots(monday.plusWeeks(2)).isEmpty());
    assertEquals(2, schedule.slots(monday.plusWeeks(3)).size());
  }

  @Test void skipsAmbiguousOrMissingSpringAndAutumnTimes() {
    var schedule = new Schedule(UUID.randomUUID(), UUID.randomUUID(), 7, LocalTime.MIDNIGHT,
        LocalTime.of(4,0), 30, ZoneId.of("America/New_York"), List.of());
    var spring = schedule.slots(LocalDate.of(2030, 3, 10));
    var autumn = schedule.slots(LocalDate.of(2030, 11, 3));
    assertEquals(5, spring.size());
    assertEquals(5, autumn.size());
    assertTrue(spring.stream().allMatch(schedule::contains));
    assertTrue(autumn.stream().allMatch(schedule::contains));
    assertTrue(autumn.stream().allMatch(s -> Duration.between(s.start(),s.end()).toMinutes() == 30));
  }
}
