package com.healthbridge.medicalrecord;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.*;
import java.util.*;
import org.springframework.security.core.Authentication;

final class MedicalModels {
  private MedicalModels() {}

  enum Role { PATIENT, DOCTOR, OTHER }
  enum Scope { READ, DOWNLOAD }
  enum State { DRAFT, ACTIVE, ARCHIVED, SUPERSEDED }
  enum DocumentState { UPLOADING, QUARANTINED, AVAILABLE, REJECTED, FAILED, DELETED }
  enum RequestState { PENDING, APPROVED, REJECTED, CANCELLED, EXPIRED }
  enum GrantState { ACTIVE, REVOKED, EXPIRED }

  record Actor(UUID id,Role role) {
    static Actor from(Authentication authentication) {
      var roles = authentication.getAuthorities().stream().map(a -> a.getAuthority()).toList();
      return new Actor(UUID.fromString(authentication.getName()), roles.contains("ROLE_PATIENT") ? Role.PATIENT :
          roles.contains("ROLE_DOCTOR") ? Role.DOCTOR : Role.OTHER);
    }
  }

  record Category(UUID id,String code,String name,String description,boolean active) {}
  record CategoryInput(@NotBlank @Pattern(regexp="[A-Z][A-Z0-9_]{1,39}") String code,
      @NotBlank @Size(max=120) String name,@NotNull @Size(max=500) String description,@NotNull Boolean active) {}
  record RecordInput(@NotNull UUID categoryId,@NotBlank @Size(max=180) String title,
      @Size(max=2000) String description,@NotNull @PastOrPresent LocalDate recordDate,UUID supplementTo) {}
  record RecordUpdate(@Positive int expectedVersion,@NotBlank @Size(max=180) String title,
      @Size(max=2000) String description,@NotNull @PastOrPresent LocalDate recordDate,
      @NotBlank @Size(max=500) String changeReason) {}
  record Change(@Positive int expectedVersion,@NotBlank @Size(max=500) String changeReason) {}
  record RecordCard(UUID id,UUID categoryId,String categoryCode,String categoryName,String title,String description,
      LocalDate recordDate,String source,State status,int versionNumber,UUID appointmentId,String appointmentReference,
      String doctorName,long documentCount,UUID supplementedRecordId) {}
  record RecordDetail(RecordCard record,Version version,List<Document> documents,boolean canEdit,boolean canDownload,boolean canUpload) {}
  record Version(UUID id,int number,String title,String description,LocalDate recordDate,State status,JsonNode clinicalContent,
      UUID createdBy,String changeReason,OffsetDateTime createdAt) {}
  record Document(UUID id,String filename,String contentType,long fileSize,String checksum,DocumentState status,
      String scanStatus,String failureCode,OffsetDateTime createdAt,boolean canDownload) {}
  record Page<T>(List<T> items,int page,int size,boolean hasNext) {}
  record Search(String title,UUID categoryId,LocalDate from,LocalDate until,UUID appointmentId,boolean archived) {}
  record NoteInput(@NotBlank @Size(max=4000) String summary,@Size(max=8000) String observations,
      @Size(max=4000) String diagnosis,@Size(max=4000) String treatment,@Size(max=4000) String followUp,
      @Positive Integer expectedVersion,@Size(max=500) String changeReason) {}
  record Medication(@NotBlank @Size(max=160) String name,@NotBlank @Size(max=80) String dosage,
      @NotBlank @Size(max=60) String unit,@NotBlank @Size(max=120) String frequency,
      @NotBlank @Size(max=120) String duration,@NotBlank @Size(max=80) String route,
      @Size(max=500) String instructions) {}
  record PrescriptionInput(@Size(max=4000) String instructions,@Size(max=4000) String followUp,
      @NotNull @Size(max=30) List<@NotNull @Valid Medication> items,
      @Positive Integer expectedVersion,@Size(max=500) String changeReason) {}
  record Clinical(UUID id,UUID recordId,UUID appointmentId,int version,State status,JsonNode content,OffsetDateTime issuedAt) {}
  record RequestInput(@NotNull UUID appointmentId,@NotNull Scope scope,@NotBlank @Size(max=400) String purpose) {}
  record Approval(@Min(1) @Max(90) int durationDays,@NotNull Scope scope) {}
  record AccessRequest(UUID id,UUID recordId,String recordTitle,UUID appointmentId,String hospitalName,String doctorName,
      Scope scope,String purpose,RequestState status,OffsetDateTime requestedAt,OffsetDateTime resolvedAt) {}
  record Grant(UUID id,UUID recordId,String recordTitle,String doctorName,Scope scope,int approvedVersion,
      GrantState status,OffsetDateTime expiresAt,OffsetDateTime revokedAt) {}
  record AuditEvent(UUID id,UUID actor,String actorName,UUID recordId,UUID documentId,String type,String outcome,
      String purpose,UUID correlationId,OffsetDateTime occurredAt) {}
  record Appointment(UUID id,UUID patientId,String patientName,UUID doctorId,String reference,String status,LocalDate date) {}
  record AppointmentRecords(Appointment appointment,List<Clinical> authored,List<RecordCard> shared) {}

  static String optional(String value) { return value==null ? "" : value.strip(); }

  static <T> Page<T> page(List<T> result,int page,int size) {
    return new Page<>(List.copyOf(result.subList(0,Math.min(size,result.size()))),page,size,result.size()>size);
  }
}
