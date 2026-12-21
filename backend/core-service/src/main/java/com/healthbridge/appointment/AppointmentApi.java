package com.healthbridge.appointment;

import static com.healthbridge.appointment.AppointmentModels.*;
import static com.healthbridge.appointment.AppointmentService.Role.*;

import com.healthbridge.insurance.AppointmentInsurance;
import io.micrometer.core.instrument.MeterRegistry;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.security.Principal;
import java.time.LocalDate;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Appointments")
class AppointmentApi {
  private final AppointmentService appointments;
  private final AppointmentQueries queries;
  private final SlotService slots;
  private final AppointmentJobs jobs;
  private final AppointmentInsurance insurance;
  private final MeterRegistry metrics;

  AppointmentApi(AppointmentService appointments, AppointmentQueries queries, SlotService slots, AppointmentJobs jobs,
      AppointmentInsurance insurance,MeterRegistry metrics) {
    this.appointments = appointments;
    this.queries = queries;
    this.slots = slots;
    this.jobs = jobs;
    this.insurance = insurance;
    this.metrics = metrics;
  }

  @GetMapping("/affiliations/{id}/slots")
  @Operation(summary = "List slots for a hospital-local consultation date")
  SlotService.Availability availability(@PathVariable UUID id, @RequestParam LocalDate date,
      @RequestParam(defaultValue="0") @Min(0) int page, @RequestParam(defaultValue="100") @Min(1) @Max(100) int size) {
    return slots.available(id,date,page,size);
  }

  @GetMapping("/slots/{id}")
  Slot slot(@PathVariable UUID id) { return slots.detail(id); }

  @GetMapping("/affiliations/{id}/slot-dates")
  @Operation(summary = "List hospital-local dates with published consultation slots")
  SlotService.SlotCalendar calendar(@PathVariable UUID id) { return slots.calendar(id); }

  @PostMapping("/appointments")
  @ResponseStatus(HttpStatus.CREATED)
  Appointment book(Principal principal, @RequestHeader("Idempotency-Key") @Pattern(regexp="[A-Za-z0-9._:-]{1,128}") String key,
      @Valid @RequestBody Booking booking) {
    try {
      Appointment booked=appointments.book(user(principal),key,booking);
      metrics.counter("healthbridge.appointment.booking","outcome","success").increment();
      return booked;
    } catch (org.springframework.web.server.ResponseStatusException failure) {
      if (failure.getStatusCode().value()==409) metrics.counter("healthbridge.appointment.booking","outcome","conflict").increment();
      throw failure;
    }
  }

  @GetMapping("/appointments/me")
  AppointmentQueries.Page<Appointment> mine(Principal principal, @RequestParam(required=false) AppointmentQueries.Group group,
      @RequestParam(defaultValue="0") @Min(0) int page, @RequestParam(defaultValue="20") @Min(1) @Max(100) int size) {
    return queries.list(user(principal),null,null,null,group,null,page,size);
  }

  @GetMapping("/appointments/{id}")
  Appointment detail(Principal principal, @PathVariable UUID id) { return appointments.detail(user(principal),PATIENT,id); }

  @GetMapping("/appointments/{id}/insurance")
  AppointmentInsurance.Details insurance(Principal principal,@PathVariable UUID id) {
    return insurance.detail(user(principal),id);
  }

  @PostMapping("/appointments/{id}/cancel")
  Appointment cancel(Principal principal, @PathVariable UUID id, @Valid @RequestBody Cancellation body) {
    return appointments.cancel(user(principal),PATIENT,id,body);
  }

  @PostMapping("/appointments/{id}/reschedule")
  Appointment reschedule(Principal principal, @PathVariable UUID id, @Valid @RequestBody Reschedule body) {
    return appointments.reschedule(user(principal),id,body);
  }

  @GetMapping("/doctors/me/appointments")
  AppointmentQueries.Page<Appointment> doctor(Principal principal, @RequestParam(required=false) LocalDate date,
      @RequestParam(required=false) UUID hospital, @RequestParam(required=false) AppointmentQueries.Group group,
      @RequestParam(defaultValue="0") @Min(0) int page, @RequestParam(defaultValue="20") @Min(1) @Max(100) int size) {
    return queries.list(null,user(principal),hospital,date,group,null,page,size);
  }

  @GetMapping("/doctors/me/appointments/{id}")
  Appointment doctorDetail(Principal principal, @PathVariable UUID id) { return appointments.detail(user(principal),DOCTOR,id); }

  @PostMapping("/doctors/me/appointments/{id}/check-in")
  Appointment checkIn(Principal principal, @PathVariable UUID id) { return appointments.transition(user(principal),id,Status.CHECKED_IN); }

  @PostMapping("/doctors/me/appointments/{id}/complete")
  Appointment complete(Principal principal, @PathVariable UUID id) { return appointments.transition(user(principal),id,Status.COMPLETED); }

  @PostMapping("/doctors/me/appointments/{id}/no-show")
  Appointment noShow(Principal principal, @PathVariable UUID id) { return appointments.transition(user(principal),id,Status.NO_SHOW); }

  @PostMapping("/doctors/me/appointments/{id}/cancel")
  Appointment doctorCancel(Principal principal, @PathVariable UUID id, @Valid @RequestBody Cancellation body) {
    return appointments.cancel(user(principal),DOCTOR,id,body);
  }

  @PostMapping("/slots/{id}/waitlist")
  QueueEntry join(Principal principal, @PathVariable UUID id) { return appointments.join(user(principal),id); }

  @GetMapping("/waitlist/me")
  AppointmentQueries.Page<AppointmentQueries.WaitlistItem> waitlist(Principal principal,
      @RequestParam(defaultValue="0") @Min(0) int page, @RequestParam(defaultValue="20") @Min(1) @Max(100) int size) {
    return queries.waiting(user(principal),page,size);
  }

  @DeleteMapping("/waitlist/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void leave(Principal principal, @PathVariable UUID id) { appointments.leave(user(principal),id); }

  @PostMapping("/waitlist/{id}/accept")
  @ResponseStatus(HttpStatus.CREATED)
  Appointment accept(Principal principal, @PathVariable UUID id,
      @RequestHeader("Idempotency-Key") @Pattern(regexp="[A-Za-z0-9._:-]{1,128}") String key, @Valid @RequestBody Offer offer) {
    return appointments.accept(user(principal),id,key,offer);
  }

  @GetMapping("/notifications")
  AppointmentQueries.Page<AppointmentQueries.Notification> notifications(Principal principal,
      @RequestParam(defaultValue="0") @Min(0) int page, @RequestParam(defaultValue="20") @Min(1) @Max(100) int size) {
    return queries.notifications(user(principal),page,size);
  }

  @GetMapping("/notifications/unread-count")
  Map<String,Long> unread(Principal principal) { return Map.of("count",queries.unread(user(principal))); }

  @PatchMapping("/notifications/{id}/read")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void read(Principal principal, @PathVariable UUID id) { queries.read(user(principal),id); }

  @GetMapping("/admin/appointments")
  AppointmentQueries.Dashboard admin(@RequestParam(required=false) UUID hospital, @RequestParam(required=false) LocalDate date,
      @RequestParam(required=false) Status status, @RequestParam(defaultValue="0") @Min(0) int page,
      @RequestParam(defaultValue="20") @Min(1) @Max(100) int size) { return queries.dashboard(hospital,date,status,page,size); }

  @GetMapping("/admin/appointments/{id}")
  Appointment adminDetail(Principal principal, @PathVariable UUID id) { return appointments.detail(user(principal),ADMIN,id); }

  @PostMapping("/admin/appointments/{id}/cancel")
  Appointment adminCancel(Principal principal, @PathVariable UUID id, @Valid @RequestBody Cancellation body) {
    return appointments.cancel(user(principal),ADMIN,id,body);
  }

  @PostMapping("/admin/appointment-slots/generate")
  @Operation(summary = "Run rolling slot generation immediately")
  Map<String,Integer> generate() { return Map.of("activated",jobs.generate()); }

  private static UUID user(Principal principal) { return UUID.fromString(principal.getName()); }
}
