package com.healthbridge.insurance;

import static com.healthbridge.insurance.InsuranceModels.*;
import static com.healthbridge.insurance.InsurancePolicies.*;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.sql.*;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class InsuranceSnapshots {
  private static final String WITH_AUTHORIZATION = """
      FROM insurance_eligibility_checks e
      LEFT JOIN LATERAL (
        SELECT a.id,a.request_status,a.expires_at FROM insurance_preauthorization_requests a
        JOIN insurance_eligibility_checks origin ON origin.id=a.eligibility_check_id
        WHERE a.eligibility_check_id=e.id OR (
          e.preauthorization_status='REQUIRED' AND a.patient_id=e.patient_id AND a.policy_id=e.policy_id
          AND a.request_status IN ('REQUESTED','APPROVED') AND a.expires_at>now()
          AND (a.appointment_id IS NULL OR a.appointment_id=e.appointment_id)
          AND origin.affiliation_id=e.affiliation_id AND origin.consultation_mode=e.consultation_mode
          AND origin.consultation_fee_snapshot=e.consultation_fee_snapshot AND origin.policy_revision=e.policy_revision
          AND origin.configuration_revision=e.configuration_revision
          AND origin.sanitized_result_details->>'specialties'=e.sanitized_result_details->>'specialties')
        ORDER BY (a.eligibility_check_id=e.id) DESC,a.requested_at DESC LIMIT 1
      ) auth ON true
      """;
  private static final String CHECKS = """
      SELECT e.*,e.sanitized_result_details->>'doctorName' AS doctor_name,
        e.sanitized_result_details->>'hospitalName' AS hospital_name,
        e.sanitized_result_details->>'providerName' AS provider_name,
        e.sanitized_result_details->>'planName' AS plan_name,
        e.sanitized_result_details->>'maskedPolicyNumber' AS masked_policy_number,
        e.sanitized_result_details->>'breakdown' AS breakdown,
        COALESCE(CASE WHEN auth.expires_at<=now() THEN 'EXPIRED' ELSE auth.request_status END,
          e.preauthorization_status) AS authorization
      """ + WITH_AUTHORIZATION;
  private final JdbcTemplate db;
  private final ObjectMapper json;

  InsuranceSnapshots(JdbcTemplate db, ObjectMapper json) { this.db = db; this.json = json; }

  Context context(CheckInput request) {
    if (request.affiliationId() != null) {
      if (request.hospitalId()!=null || request.mode()==null)
        throw InsuranceErrors.badRequest("Select a consultation mode and one affiliation.");
      return db.query("""
          SELECT * FROM discoverable_affiliations WHERE affiliation_id=? AND mode IN ('BOTH',?)
          """, (r,i) -> new Context(request.affiliationId(), uuid(r,"doctor_id"), uuid(r,"hospital_id"),
          r.getString("doctor_name"), r.getString("hospital_name"), request.mode(), r.getBigDecimal("fee")),
          request.affiliationId(),request.mode().name()).stream().findFirst().orElseThrow(InsuranceErrors::missing);
    }
    if (request.hospitalId()==null || request.mode()!=null)
      throw InsuranceErrors.badRequest("Select a verified hospital for a preliminary network check.");
    return db.query("""
        SELECT name FROM hospitals WHERE id=? AND active AND verification_status='APPROVED'
        """, (r,i) -> new Context(null,null,request.hospitalId(),null,r.getString(1),null,null),request.hospitalId())
        .stream().findFirst().orElseThrow(InsuranceErrors::missing);
  }

  NetworkInput network(Candidate candidate, Context context, LocalDate day) {
    var policy = candidate.policy();
    return db.query("""
        SELECT network_status,provider_hospital_reference FROM insurance_hospital_networks
        WHERE provider_id=? AND hospital_id=? AND (plan_id IS NULL OR plan_id=?)
          AND effective_from<=? AND (effective_until IS NULL OR effective_until>=?)
        ORDER BY (plan_id IS NOT NULL) DESC,effective_from DESC,id LIMIT 1
        """,(r,i) -> new NetworkInput(Network.valueOf(r.getString(1)),r.getString(2)),
        policy.providerId(),context.hospitalId(),policy.planId(),day,day)
        .stream().findFirst().orElse(new NetworkInput(Network.OUT_OF_NETWORK,null));
  }

  Rule rule(UUID plan, Context context, LocalDate day) {
    if (context.affiliationId()==null) return null;
    return db.query("""
        SELECT * FROM insurance_coverage_rules c WHERE c.plan_id=? AND c.active
          AND c.service_type='CONSULTATION' AND c.consultation_mode IN ('BOTH',?)
          AND c.effective_from<=? AND (c.effective_until IS NULL OR c.effective_until>=?)
          AND (c.specialization_id IS NULL OR EXISTS (SELECT 1 FROM doctor_specializations d
            JOIN specializations s ON s.id=d.specialization_id AND s.active
            WHERE d.doctor_id=? AND d.specialization_id=c.specialization_id))
        ORDER BY (c.specialization_id IS NOT NULL) DESC,(c.consultation_mode<>'BOTH') DESC,c.effective_from DESC,c.id LIMIT 1
        """,(r,i) -> new Rule(r.getBigDecimal("coverage_percentage"),r.getBigDecimal("deductible_amount"),
        r.getBigDecimal("copayment_percentage"),r.getBigDecimal("maximum_coverage_amount"),r.getBigDecimal("remaining_benefit"),
        r.getBoolean("preauthorization_required")),plan,context.mode().name(),day,day,context.doctorId())
        .stream().findFirst().orElse(null);
  }

  String specialtyVersion(UUID doctor) {
    if (doctor == null) return "";
    return db.queryForObject("""
        SELECT COALESCE(string_agg(s.id::text,',' ORDER BY s.id),'') FROM doctor_specializations d
        JOIN specializations s ON s.id=d.specialization_id AND s.active WHERE d.doctor_id=?
        """,String.class,doctor);
  }

  long revision() {
    return db.queryForObject("SELECT revision FROM insurance_configuration_revision",Long.class);
  }

  Optional<Check> reusable(UUID patient, Candidate candidate, Context context, long revision,
      String specialties, OffsetDateTime now) {
    return db.query(CHECKS + """
        WHERE e.patient_id=? AND e.policy_id=? AND e.policy_revision=? AND e.configuration_revision=?
          AND e.hospital_id=? AND e.affiliation_id IS NOT DISTINCT FROM CAST(? AS uuid)
          AND e.consultation_mode IS NOT DISTINCT FROM CAST(? AS varchar)
          AND e.consultation_fee_snapshot IS NOT DISTINCT FROM CAST(? AS numeric)
          AND e.sanitized_result_details->>'specialties'=? AND e.expires_at>? AND e.appointment_id IS NULL
        ORDER BY e.checked_at DESC,e.id DESC LIMIT 1
        """,this::check,patient,candidate.policy().id(),candidate.revision(),revision,context.hospitalId(),
        context.affiliationId(),context.mode()==null ? null : context.mode().name(),context.fee(),specialties,now)
        .stream().findFirst();
  }

  Check insert(UUID patient, Candidate candidate, Context context, long revision, String specialties, Check check) {
    var details = json.createObjectNode().put("doctorName",context.doctorName()).put("hospitalName",context.hospitalName())
        .put("providerName",check.providerName()).put("planName",check.planName()).put("specialties",specialties)
        .put("maskedPolicyNumber",check.maskedPolicyNumber()).put("simulated",true);
    details.set("breakdown",json.valueToTree(check.breakdown()));
    db.update("""
        INSERT INTO insurance_eligibility_checks(id,patient_id,policy_id,provider_id,doctor_id,hospital_id,
          affiliation_id,service_type,consultation_mode,consultation_fee_snapshot,eligibility_status,network_status,
          policy_verification_status,preauthorization_status,estimated_covered_amount,estimated_patient_amount,currency,
          provider_reference,checked_at,expires_at,failure_code,sanitized_result_details,policy_revision,configuration_revision)
        VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,CAST(? AS jsonb),?,?)
        """,check.id(),patient,check.policyId(),check.providerId(),context.doctorId(),context.hospitalId(),context.affiliationId(),
        context.service(),context.mode()==null ? null : context.mode().name(),context.fee(),check.eligibilityStatus().name(),
        check.networkStatus().name(),check.policyVerificationStatus().name(),check.preauthorizationStatus().name(),
        check.estimatedCoveredAmount(),check.estimatedPatientAmount(),check.currency(),check.providerReference(),
        check.checkedAt(),check.expiresAt(),check.failureCode(),details.toString(),candidate.revision(),revision);
    return check.preauthorizationStatus()==Authorization.REQUIRED ? own(patient,check.id()) : check;
  }

  Check own(UUID patient, UUID id) {
    return db.query(CHECKS + " WHERE e.patient_id=? AND e.id=?",this::check,patient,id)
        .stream().findFirst().orElseThrow(InsuranceErrors::missing);
  }

  Page<Check> history(UUID patient,String search,int page,int size) {
    return page(db.query(CHECKS + """
        WHERE e.patient_id=? AND strpos(lower(concat_ws(' ',
          e.sanitized_result_details->>'doctorName', e.sanitized_result_details->>'hospitalName',
          e.sanitized_result_details->>'providerName', e.sanitized_result_details->>'planName')),lower(?))>0
        ORDER BY e.checked_at DESC,e.id DESC LIMIT ? OFFSET ?
        """,this::check,patient,search,size+1,(long)page*size),page,size);
  }

  Optional<Check> forBooking(UUID patient, UUID policy, UUID id, UUID affiliation, String mode,
      BigDecimal fee, long revision, OffsetDateTime now, OffsetDateTime serviceAt, boolean requireUnused) {
    return db.query(CHECKS + """
        JOIN patient_insurance_policies p ON p.id=e.policy_id
        WHERE e.patient_id=? AND e.policy_id=? AND e.id=? AND e.affiliation_id=?
          AND e.consultation_mode=? AND e.consultation_fee_snapshot=? AND e.expires_at>? AND e.configuration_revision=?
          AND e.policy_revision=p.revision AND p.policy_status<>'INACTIVE'
          AND (NOT ? OR e.appointment_id IS NULL)
          AND e.sanitized_result_details->>'specialties'=(SELECT COALESCE(string_agg(s.id::text,',' ORDER BY s.id),'')
            FROM doctor_specializations d JOIN specializations s ON s.id=d.specialization_id AND s.active
            WHERE d.doctor_id=e.doctor_id)
          AND (e.eligibility_status IN ('ELIGIBLE','PARTIALLY_COVERED') OR
            (e.eligibility_status='PRE_AUTH_REQUIRED' AND auth.request_status='APPROVED' AND auth.expires_at>GREATEST(?,?)))
          AND e.estimated_covered_amount>0
        """,this::check,patient,policy,id,affiliation,mode,fee,now,revision,requireUnused,now,serviceAt)
        .stream().findFirst();
  }

  void linkAuthorization(UUID check, UUID appointment) {
    db.update("UPDATE insurance_preauthorization_requests SET appointment_id=? WHERE id=(SELECT auth.id "
        + WITH_AUTHORIZATION + " WHERE e.id=?)",appointment,check);
  }

  private Check check(ResultSet row,int index) throws SQLException {
    var mode = row.getString("consultation_mode");
    var breakdown = row.getString("breakdown");
    try {
      return new Check(uuid(row,"id"),uuid(row,"policy_id"),uuid(row,"provider_id"),uuid(row,"appointment_id"),
          uuid(row,"affiliation_id"),row.getString("doctor_name"),row.getString("hospital_name"),
          row.getString("provider_name"),row.getString("plan_name"),row.getString("masked_policy_number"),
          row.getString("service_type"),mode==null ? null : Mode.valueOf(mode),row.getBigDecimal("consultation_fee_snapshot"),
          Eligibility.valueOf(row.getString("eligibility_status")),Network.valueOf(row.getString("network_status")),
          PolicyVerification.valueOf(row.getString("policy_verification_status")),Authorization.valueOf(row.getString("authorization")),
          row.getBigDecimal("estimated_covered_amount"),row.getBigDecimal("estimated_patient_amount"),row.getString("currency"),
          row.getString("provider_reference"),time(row,"checked_at"),time(row,"expires_at"),row.getString("failure_code"),
          breakdown==null ? null : json.readValue(breakdown,Breakdown.class));
    } catch (JsonProcessingException e) {
      throw new SQLException("Invalid stored insurance estimate",e);
    }
  }
}
