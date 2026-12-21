package com.healthbridge.insurance;

import static com.healthbridge.insurance.InsuranceModels.*;
import static com.healthbridge.insurance.InsurancePolicies.*;
import com.healthbridge.infrastructure.messaging.DomainEvents;
import java.sql.*;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class InsurancePreauthorization {
  private final JdbcTemplate db;
  private final InsurancePolicies policies;
  private final InsuranceSnapshots snapshots;
  private final DomainEvents events;

  InsurancePreauthorization(JdbcTemplate db, InsurancePolicies policies, InsuranceSnapshots snapshots, DomainEvents events) {
    this.db = db;
    this.policies = policies;
    this.snapshots = snapshots;
    this.events = events;
  }

  @Transactional
  public AuthorizationView request(UUID patient, UUID checkId, String key) {
    policies.lock(patient);
    long revision = policies.lockConfiguration();
    resolve(patient);
    var saved = db.query("""
        SELECT * FROM insurance_preauthorization_requests WHERE patient_id=? AND request_key=?
        """,this::map,patient,key).stream().findFirst();
    if (saved.isPresent()) {
      if (!saved.get().eligibilityCheckId().equals(checkId))
        throw InsuranceErrors.conflict("This idempotency key belongs to a different request.");
      return saved.get();
    }
    var check = snapshots.own(patient,checkId);
    var existing = db.query("""
        SELECT * FROM insurance_preauthorization_requests WHERE eligibility_check_id=?
        """,this::map,checkId).stream().findFirst();
    if (existing.isPresent()) return existing.get();
    var now = EligibilityService.now();
    var scenario = db.query("""
        SELECT l.coverage_type FROM insurance_eligibility_checks e JOIN patient_insurance_policies p ON p.id=e.policy_id
        JOIN insurance_plans l ON l.id=p.plan_id
        JOIN discoverable_affiliations f ON f.affiliation_id=e.affiliation_id
        WHERE e.id=? AND e.patient_id=? AND e.expires_at>? AND e.configuration_revision=?
          AND e.policy_revision=p.revision AND p.policy_status<>'INACTIVE'
          AND e.consultation_fee_snapshot=f.fee AND f.mode IN ('BOTH',e.consultation_mode)
          AND e.eligibility_status='PRE_AUTH_REQUIRED' AND e.appointment_id IS NULL
        """,(r,i) -> r.getString(1),checkId,patient,now,revision).stream().findFirst()
        .orElseThrow(() -> InsuranceErrors.conflict("Refresh eligibility before you request preauthorization."));
    var duplicate = db.query("""
        SELECT a.* FROM insurance_preauthorization_requests a
          JOIN insurance_eligibility_checks previous ON previous.id=a.eligibility_check_id
          JOIN insurance_eligibility_checks selected ON selected.id=?
          WHERE a.patient_id=? AND a.policy_id=? AND a.request_status IN ('REQUESTED','APPROVED')
            AND a.expires_at>now() AND a.appointment_id IS NULL AND previous.affiliation_id=selected.affiliation_id
            AND previous.consultation_mode=selected.consultation_mode
            AND previous.consultation_fee_snapshot=selected.consultation_fee_snapshot
            AND previous.policy_revision=selected.policy_revision
            AND previous.configuration_revision=selected.configuration_revision
            AND previous.sanitized_result_details->>'specialties'=selected.sanitized_result_details->>'specialties'
        ORDER BY a.requested_at DESC LIMIT 1
        """,this::map,checkId,patient,check.policyId()).stream().findFirst();
    if (duplicate.isPresent()) return duplicate.get();
    var outcome = switch (scenario) {
      case "PREAUTH_REJECT" -> Authorization.REJECTED;
      case "PREAUTH_EXPIRE" -> Authorization.EXPIRED;
      default -> Authorization.APPROVED;
    };
    var id = UUID.randomUUID();
    db.update("""
        INSERT INTO insurance_preauthorization_requests(id,patient_id,policy_id,eligibility_check_id,request_key,
          provider_reference,request_status,requested_at,expires_at,simulated_outcome,sanitized_response_details)
        VALUES (?,?,?,?,?,?,'REQUESTED',?,?,?, '{"simulated":true}')
        """,id,patient,check.policyId(),checkId,key,"SIM-AUTH-"+id,now,now.plusDays(30),outcome.name());
    events.enqueue("InsurancePreauthorizationRequested","preauthorization",id,null,"insurance.preauthorization.requested",3);
    return detail(patient,id);
  }

  AuthorizationView detail(UUID patient, UUID id) {
    resolve(patient);
    return db.query("""
        SELECT * FROM insurance_preauthorization_requests WHERE patient_id=? AND id=?
        """,this::map,patient,id).stream().findFirst().orElseThrow(InsuranceErrors::missing);
  }

  Page<AuthorizationView> list(UUID patient,int page,int size) {
    resolve(patient);
    return page(db.query("""
        SELECT * FROM insurance_preauthorization_requests WHERE patient_id=?
        ORDER BY requested_at DESC,id DESC LIMIT ? OFFSET ?
        """,this::map,patient,size+1,(long)page*size),page,size);
  }

  @Scheduled(fixedDelayString="${healthbridge.insurance.preauthorization-poll:10000}")
  void resolveScheduled() { resolve(null); }

  private void resolve(UUID patient) {
    db.update("""
        UPDATE insurance_preauthorization_requests SET request_status=CASE
          WHEN expires_at<=now() THEN 'EXPIRED' ELSE simulated_outcome END,resolved_at=now()
        WHERE (CAST(? AS uuid) IS NULL OR patient_id=?)
          AND ((request_status='REQUESTED' AND requested_at<=now()-interval '3 seconds'
              AND (NOT ? OR NOT EXISTS (SELECT 1 FROM outbox_events o
                WHERE o.aggregate_id=insurance_preauthorization_requests.id AND o.routing_key='insurance.preauthorization.requested')))
            OR (request_status='APPROVED' AND expires_at<=now()))
        """,patient,patient,events.enabled());
  }

  private AuthorizationView map(ResultSet r,int index) throws SQLException {
    return new AuthorizationView(uuid(r,"id"),uuid(r,"eligibility_check_id"),uuid(r,"appointment_id"),
        r.getString("provider_reference"),Authorization.valueOf(r.getString("request_status")),
        time(r,"requested_at"),time(r,"resolved_at"),time(r,"expires_at"),true);
  }
}
