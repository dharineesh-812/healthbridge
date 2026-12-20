package com.healthbridge.medicalrecord;

import static com.healthbridge.medicalrecord.ClinicalRecords.Kind.*;
import static com.healthbridge.medicalrecord.MedicalModels.*;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
@Tag(name="Clinical documentation")
class ClinicalRecordApi {
  private final ClinicalRecords clinical;
  private final MedicalRecords records;

  ClinicalRecordApi(ClinicalRecords clinical,MedicalRecords records) {
    this.clinical = clinical;
    this.records = records;
  }

  @GetMapping("/doctors/me/appointments/{id}/medical-records")
  AppointmentRecords appointment(Authentication auth,@PathVariable UUID id) { return clinical.appointment(Actor.from(auth),id); }

  @GetMapping("/doctors/me/appointments/{id}/consultation-notes")
  List<Clinical> notes(Authentication auth,@PathVariable UUID id) {
    return clinical.appointment(Actor.from(auth),id).authored().stream()
        .filter(record -> record.content().path("kind").asText().equals("NOTE")).toList();
  }

  @PostMapping("/doctors/me/appointments/{id}/consultation-notes")
  @ResponseStatus(HttpStatus.CREATED)
  Clinical createNote(Authentication auth,@PathVariable UUID id,@Valid @RequestBody NoteInput input) {
    return clinical.createNote(Actor.from(auth),id,input);
  }

  @GetMapping("/consultation-notes/{id}")
  Clinical note(Authentication auth,@PathVariable UUID id) { return clinical.load(Actor.from(auth),NOTE,id,true); }

  @PutMapping("/consultation-notes/{id}")
  Clinical updateNote(Authentication auth,@PathVariable UUID id,@Valid @RequestBody NoteInput input) {
    return clinical.updateNote(Actor.from(auth),id,input);
  }

  @PostMapping("/consultation-notes/{id}/finalize")
  Clinical finalizeNote(Authentication auth,@PathVariable UUID id,@Valid @RequestBody Change input) {
    return clinical.finalizeRecord(Actor.from(auth),NOTE,id,input);
  }

  @PostMapping("/doctors/me/appointments/{id}/prescriptions")
  @ResponseStatus(HttpStatus.CREATED)
  Clinical createPrescription(Authentication auth,@PathVariable UUID id,@Valid @RequestBody PrescriptionInput input) {
    return clinical.createPrescription(Actor.from(auth),id,input);
  }

  @GetMapping("/prescriptions/{id}")
  Clinical prescription(Authentication auth,@PathVariable UUID id) { return clinical.load(Actor.from(auth),PRESCRIPTION,id,true); }

  @PutMapping("/prescriptions/{id}")
  Clinical updatePrescription(Authentication auth,@PathVariable UUID id,@Valid @RequestBody PrescriptionInput input) {
    return clinical.updatePrescription(Actor.from(auth),id,input);
  }

  @PostMapping("/prescriptions/{id}/issue")
  Clinical issuePrescription(Authentication auth,@PathVariable UUID id,@Valid @RequestBody Change input) {
    return clinical.finalizeRecord(Actor.from(auth),PRESCRIPTION,id,input);
  }

  @GetMapping("/prescriptions/me")
  Page<RecordCard> prescriptions(Authentication auth,@RequestParam(defaultValue="0") @Min(0) int page,
      @RequestParam(defaultValue="20") @Min(1) @Max(100) int size) { return clinical.prescriptions(Actor.from(auth),page,size); }

  @GetMapping("/doctors/me/shared-medical-records")
  Page<RecordCard> shared(Authentication auth,@RequestParam(defaultValue="0") @Min(0) int page,
      @RequestParam(defaultValue="20") @Min(1) @Max(100) int size) {
    return records.shared(Actor.from(auth),null,page,size);
  }
}
