package com.healthbridge.insurance;

import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;

final class InsuranceModels {
  private InsuranceModels() {}

  enum Mode { IN_PERSON, VIDEO }
  enum RuleMode { IN_PERSON, VIDEO, BOTH }
  enum Relationship { SELF, SPOUSE, CHILD, PARENT, OTHER }
  enum Eligibility { ELIGIBLE, INELIGIBLE, PARTIALLY_COVERED, PRE_AUTH_REQUIRED, PENDING, UNKNOWN }
  enum Network { IN_NETWORK, OUT_OF_NETWORK, UNKNOWN }
  enum PolicyVerification { VALID, EXPIRED, INVALID, UNKNOWN }
  enum Authorization { NOT_REQUIRED, REQUIRED, REQUESTED, APPROVED, REJECTED, EXPIRED, UNKNOWN }
  enum Scenario { NORMAL, INVALID, EXPIRED, TIMEOUT, UNAVAILABLE, MALFORMED, RATE_LIMITED }

  record PolicyInput(@NotNull UUID providerId, @NotNull UUID planId,
      @NotBlank @Size(max=45) String policyNumber, @NotBlank @Size(max=120) String policyholderName,
      @NotNull Relationship relationship, @NotNull LocalDate validFrom, @NotNull LocalDate validUntil,
      boolean primaryPolicy) {}
  record PolicyUpdate(@NotBlank @Size(max=120) String policyholderName, @NotNull Relationship relationship,
      @NotNull LocalDate validFrom, @NotNull LocalDate validUntil) {}
  record Policy(UUID id, UUID providerId, UUID planId, String providerCode, String providerName, String planName,
      String maskedPolicyNumber, String policyholderName, Relationship relationship,
      LocalDate validFrom, LocalDate validUntil, String policyStatus, boolean primaryPolicy,
      PolicyVerification policyVerificationStatus) {}
  record Candidate(Policy policy, long revision, Scenario scenario, Scenario providerScenario, boolean available) {}
  record CheckInput(UUID affiliationId, UUID hospitalId, Mode mode, boolean refresh) {}
  record Context(UUID affiliationId, UUID doctorId, UUID hospitalId, String doctorName, String hospitalName,
      Mode mode, BigDecimal fee) {
    String service() { return affiliationId == null ? "HOSPITAL" : "CONSULTATION"; }
  }
  record Rule(BigDecimal percentage, BigDecimal deductible, BigDecimal copayment, BigDecimal maximum,
      BigDecimal remaining, boolean preauthorization) {}
  record NetworkInput(Network status, String reference) {}
  record ProviderInput(Scenario scenario, NetworkInput network, Rule rule, String service) {}
  record ProviderResult(PolicyVerification policy, Network network, Rule rule, String reference) {}
  record Breakdown(BigDecimal coveragePercentage, BigDecimal deductibleAmount, BigDecimal copaymentPercentage,
      BigDecimal maximumCoverageAmount, BigDecimal remainingBenefit, String calculation) {}
  record Estimate(BigDecimal covered, BigDecimal patient, Breakdown breakdown) {}
  record Check(UUID id, UUID policyId, UUID providerId, UUID appointmentId, UUID affiliationId,
      String doctorName, String hospitalName, String providerName, String planName, String maskedPolicyNumber,
      String serviceType, Mode consultationMode, BigDecimal consultationFee, Eligibility eligibilityStatus,
      Network networkStatus, PolicyVerification policyVerificationStatus, Authorization preauthorizationStatus,
      BigDecimal estimatedCoveredAmount, BigDecimal estimatedPatientAmount, String currency, String providerReference,
      OffsetDateTime checkedAt, OffsetDateTime expiresAt, String failureCode, Breakdown breakdown) {}
  record Comparison(List<Check> results, UUID recommendedCheckId, boolean noPolicy, boolean simulated) {}
  record CatalogProvider(UUID id, String code, String name, String description, String integrationType,
      List<String> capabilities) {}
  record Plan(UUID id, UUID providerId, String code, String name, String description, String coverageType) {}
  record Page<T>(List<T> items, int page, int size, boolean hasNext) {}
  record AuthorizationInput(@NotNull UUID eligibilityCheckId) {}
  record AuthorizationView(UUID id, UUID eligibilityCheckId, UUID appointmentId, String providerReference,
      Authorization status, OffsetDateTime requestedAt, OffsetDateTime resolvedAt, OffsetDateTime expiresAt,
      boolean simulated) {}
}
