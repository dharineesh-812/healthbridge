
package com.healthbridge.research;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

final class ResearchModels {
  private ResearchModels() {}

  enum Category { AGE_GROUP, REGION, RECORD_CATEGORY, CONSULTATION_QUARTER }
  enum Region { NORTH, SOUTH, EAST, WEST, CENTRAL }
  enum Decision { APPROVED, REJECTED, CHANGES_REQUESTED, SUSPENDED }

  record Criteria(@Min(18) @Max(100) Integer minAge, @Min(18) @Max(100) Integer maxAge, Region region) {
    boolean matches(Integer age, Region actual) {
      return (region == null || region == actual)
          && (minAge == null || age != null && age >= minAge)
          && (maxAge == null || age != null && age <= maxAge);
    }

    @AssertTrue(message = "Maximum age cannot be below minimum age")
    public boolean isAgeRangeValid() { return minAge == null || maxAge == null || minAge <= maxAge; }
  }

  record Proposal(
      @NotBlank @Size(max=150) String title,
      @NotBlank @Size(max=2000) String description,
      @NotBlank @Size(max=2000) String objectives,
      @NotBlank @Size(max=2000) String purpose,
      @NotBlank @Size(max=2000) String outcomes,
      @NotBlank @Size(max=2000) String privacy,
      @NotEmpty @Size(max=4) Set<@NotNull Category> categories,
      @NotNull @Valid Criteria criteria,
      @Min(1) @Max(180) int durationDays,
      @Min(1) @Max(90) int retentionDays,
      boolean exportRequested) {}

  record Change(@Min(1) int expectedVersion, @NotNull @Valid Proposal proposal) {}
  record VersionAction(@Min(1) int expectedVersion) {}
  record ReviewInput(@Min(1) int expectedVersion, @NotBlank @Size(max=1500) String notes,
      @Size(max=4) Set<@NotNull Category> categories, boolean exportAllowed) {}
  record Grant(@AssertTrue boolean confirmed, @NotEmpty @Size(max=4) Set<@NotNull Category> categories, boolean exportAllowed) {}
  record DatasetInput(@Size(max=4) Set<@NotNull Category> categories) {}
  record Profile(String name, String institution, String domain) {}
  record Page<T>(List<T> items, int page, boolean hasNext) {}
  record Project(UUID id, UUID owner, String status, int version, OffsetDateTime start, OffsetDateTime end) {}
  record Review(String decision, String notes, Set<Category> categories, boolean exportAllowed, OffsetDateTime reviewedAt) {}
  record Version(int version, Proposal proposal, Profile researcher, OffsetDateTime createdAt, List<Review> reviews) {}
  record ProjectView(UUID id, String status, int version, String title, Profile researcher, OffsetDateTime start, OffsetDateTime end) {}
  record Details(ProjectView project, Version revision) {}
  record Participation(UUID id, UUID projectId, int version, String status, String title, String purpose,
      Profile researcher, Set<Category> categories, boolean exportAllowed, int retentionDays,
      OffsetDateTime projectEndsAt, OffsetDateTime expiresAt, OffsetDateTime decidedAt, OffsetDateTime withdrawnAt) {}
  record AuditEvent(String event, String outcome, OffsetDateTime occurredAt) {}
  record AdminAuditEvent(String event, String outcome, OffsetDateTime occurredAt,
      UUID actorId, UUID projectId, UUID resourceId, UUID correlationId) {}
  record Overview(Map<String, Long> projectCounts, long availableDatasets, List<AuditEvent> activity) {}
  record Summary(String eligible, String invited, String participating) {}
  record Candidate(UUID id, Integer age, Region region) {}
  record Member(UUID consent, UUID patient, OffsetDateTime expiresAt) {}
  record Cell(String label, String countBand) {}
  record Chart(Category category, boolean suppressed, List<Cell> cells) {}
  record Snapshot(String disclosure, String participantBand, List<Chart> charts) {}
  record Dataset(UUID id, UUID projectId, int projectVersion, int datasetVersion, String status,
      Set<Category> categories, boolean exportAllowed, OffsetDateTime generatedAt, OffsetDateTime expiresAt) {}
  record Job(Dataset dataset, String status, String failureCode) {}
  record Export(UUID id, String format) {}
}
