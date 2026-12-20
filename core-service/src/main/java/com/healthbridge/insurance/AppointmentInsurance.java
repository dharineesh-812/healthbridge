package com.healthbridge.insurance;

import static com.healthbridge.insurance.InsuranceModels.*;
import static com.healthbridge.insurance.InsurancePolicies.*;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AppointmentInsurance {
  public record Details(String paymentPreference, BigDecimal consultationFee, String currency,
      UUID policyId, UUID eligibilityCheckId, String providerName, String planName, String maskedPolicyNumber,
      String eligibilityStatus, BigDecimal estimatedCoveredAmount, BigDecimal estimatedPatientAmount,
      String preauthorizationStatus, OffsetDateTime checkedAt, OffsetDateTime expiresAt, boolean invalidated,
      boolean simulated) {}

  private final JdbcTemplate db;
  private final InsurancePolicies policies;
  private final InsuranceSnapshots snapshots;

  AppointmentInsurance(JdbcTemplate db, InsurancePolicies policies, InsuranceSnapshots snapshots) {
    this.db = db;
    this.policies = policies;
    this.snapshots = snapshots;
  }

  @Transactional(propagation=Propagation.MANDATORY)
  public void attach(UUID appointment, UUID patient, UUID policy, UUID check, UUID affiliation,
      String mode, BigDecimal fee, OffsetDateTime serviceAt, OffsetDateTime now) {
    if (policy==null && check==null) return;
    if (policy==null || check==null) throw InsuranceErrors.badRequest("Select both an insurance policy and an eligibility check.");
    var estimate = snapshots.forBooking(patient,policy,check,affiliation,mode,fee,policies.lockConfiguration(),now,serviceAt,true)
        .orElseThrow(() -> InsuranceErrors.conflict("This insurance estimate is unavailable for the selected consultation. Refresh eligibility or choose self-pay."));
    db.update("""
        INSERT INTO appointment_insurance_details(appointment_id,policy_id,eligibility_check_id,eligibility_status_snapshot,
          estimated_covered_amount,estimated_patient_amount,currency,preauthorization_status)
        VALUES (?,?,?,?,?,?,?,?)
        """,appointment,policy,check,estimate.eligibilityStatus().name(),estimate.estimatedCoveredAmount(),
        estimate.estimatedPatientAmount(),estimate.currency(),estimate.preauthorizationStatus().name());
    db.update("UPDATE insurance_eligibility_checks SET appointment_id=? WHERE id=?",appointment,check);
    if (estimate.preauthorizationStatus()==Authorization.APPROVED) snapshots.linkAuthorization(check,appointment);
  }

  @Transactional(propagation=Propagation.MANDATORY)
  public void reschedule(UUID appointment, UUID patient, UUID affiliation, String mode, BigDecimal fee,
      OffsetDateTime serviceAt, OffsetDateTime now) {
    var current = detail(patient,appointment);
    if (current.policyId()==null || current.invalidated()) return;
    if (snapshots.forBooking(patient,current.policyId(),current.eligibilityCheckId(),affiliation,mode,fee,
        policies.lockConfiguration(),now,serviceAt,false).isEmpty()) {
      db.update("UPDATE appointment_insurance_details SET invalidated_at=?,updated_at=? WHERE appointment_id=?",now,now,appointment);
    }
  }

  public Details detail(UUID patient, UUID appointment) {
    return db.query("""
        SELECT a.fee,a.currency,b.policy_id,b.eligibility_check_id,b.eligibility_status_snapshot,
          b.estimated_covered_amount,b.estimated_patient_amount,b.preauthorization_status,b.invalidated_at,
          e.checked_at,e.expires_at,e.sanitized_result_details->>'providerName' AS provider_name,
          e.sanitized_result_details->>'planName' AS plan_name,e.sanitized_result_details->>'maskedPolicyNumber' AS mask
        FROM appointments a LEFT JOIN appointment_insurance_details b ON b.appointment_id=a.id
          LEFT JOIN insurance_eligibility_checks e ON e.id=b.eligibility_check_id
        WHERE a.id=? AND a.patient_id=?
        """,(r,i) -> {
          var policy = uuid(r,"policy_id");
          boolean invalidated = time(r,"invalidated_at")!=null;
          return new Details(policy==null ? "SELF_PAY" : "INSURANCE", r.getBigDecimal("fee"),r.getString("currency"),
              policy,uuid(r,"eligibility_check_id"),r.getString("provider_name"),r.getString("plan_name"),r.getString("mask"),
              r.getString("eligibility_status_snapshot"),r.getBigDecimal("estimated_covered_amount"),
              r.getBigDecimal("estimated_patient_amount"),r.getString("preauthorization_status"),
              time(r,"checked_at"),time(r,"expires_at"),invalidated,policy!=null);
        },appointment,patient).stream().findFirst().orElseThrow(InsuranceErrors::missing);
  }
}
