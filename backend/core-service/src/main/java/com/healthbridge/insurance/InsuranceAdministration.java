package com.healthbridge.insurance;

import static com.healthbridge.insurance.InsuranceModels.*;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class InsuranceAdministration {
  enum ProviderSimulation { NORMAL, TIMEOUT, UNAVAILABLE, MALFORMED, RATE_LIMITED }
  enum CoverageType { STANDARD, PREAUTH_APPROVE, PREAUTH_REJECT, PREAUTH_EXPIRE }
  record ProviderInput(@NotBlank @Pattern(regexp="[A-Z][A-Z0-9_]{1,31}") String code,
      @NotBlank @Size(max=120) String name, @NotNull @Size(max=500) String description,
      @NotNull Boolean active,@NotNull ProviderSimulation simulation) {}
  record StatusInput(@NotNull Boolean active) {}
  record PlanInput(@NotNull UUID providerId, @NotBlank @Pattern(regexp="[A-Z][A-Z0-9_]{1,31}") String code,
      @NotBlank @Size(max=120) String name, @NotNull @Size(max=500) String description,
      @NotNull CoverageType coverageType,@NotNull Boolean active) {}
  record NetworkInput(@NotNull UUID providerId, UUID planId, @NotNull UUID hospitalId,
      @NotBlank @Size(max=80) String reference, @NotNull Network status,
      @NotNull LocalDate effectiveFrom, LocalDate effectiveUntil) {}
  record RuleInput(@NotNull UUID planId, UUID specializationId, @NotNull RuleMode mode,
      @NotNull @DecimalMin("0") @DecimalMax("100") @Digits(integer=3,fraction=2) BigDecimal percentage,
      @NotNull @PositiveOrZero @Digits(integer=10,fraction=2) BigDecimal deductible,
      @NotNull @DecimalMin("0") @DecimalMax("100") @Digits(integer=3,fraction=2) BigDecimal copayment,
      @NotNull @PositiveOrZero @Digits(integer=10,fraction=2) BigDecimal maximum,
      @NotNull @PositiveOrZero @Digits(integer=10,fraction=2) BigDecimal remaining,
      @NotNull Boolean preauthorization, @NotNull LocalDate effectiveFrom, LocalDate effectiveUntil,
      @NotNull Boolean active) {}

  private final JdbcTemplate db;
  private final InsuranceProviderRegistry registry;

  InsuranceAdministration(JdbcTemplate db, InsuranceProviderRegistry registry) { this.db = db; this.registry = registry; }

  enum Resource {
    PROVIDERS("insurance_providers"), PLANS("insurance_plans"),
    NETWORKS("insurance_hospital_networks"), RULES("insurance_coverage_rules");
    final String table;
    Resource(String table) { this.table = table; }
  }

  Page<Map<String,Object>> list(Resource resource,int page,int size) {
    return InsurancePolicies.page(db.queryForList("SELECT * FROM " + resource.table + " ORDER BY id LIMIT ? OFFSET ?",
        size+1,(long)page*size),page,size);
  }

  @Transactional
  public UUID provider(UUID id, ProviderInput body) {
    if (body.active()) registry.require(body.code(),true);
    touch();
    if (id==null) return db.queryForObject("""
        INSERT INTO insurance_providers(provider_code,provider_name,description,active,simulation)
        VALUES (?,?,?,?,?) RETURNING id
        """,UUID.class,body.code(),body.name().strip(),body.description(),body.active(),body.simulation().name());
    requireChanged(db.update("""
        UPDATE insurance_providers SET provider_name=?,description=?,active=?,simulation=?,updated_at=now()
        WHERE id=? AND provider_code=?
        """,body.name().strip(),body.description(),body.active(),body.simulation().name(),id,body.code()));
    return id;
  }

  @Transactional
  public UUID status(UUID id, StatusInput body) {
    touch();
    var code = db.query("SELECT provider_code FROM insurance_providers WHERE id=? AND integration_type='SIMULATED'",
        (r,i) -> r.getString(1),id).stream().findFirst().orElseThrow(InsuranceErrors::missing);
    if (body.active()) registry.require(code,true);
    requireChanged(db.update("UPDATE insurance_providers SET active=?,updated_at=now() WHERE id=?",body.active(),id));
    return id;
  }

  @Transactional
  public UUID plan(UUID id, PlanInput body) {
    touch();
    if (id==null) return db.queryForObject("""
        INSERT INTO insurance_plans(provider_id,plan_code,plan_name,description,coverage_type,active)
        VALUES (?,?,?,?,?,?) RETURNING id
        """,UUID.class,body.providerId(),body.code(),body.name().strip(),body.description(),body.coverageType().name(),body.active());
    requireChanged(db.update("""
        UPDATE insurance_plans SET plan_code=?,plan_name=?,description=?,coverage_type=?,active=?,updated_at=now()
        WHERE id=? AND provider_id=?
        """,body.code(),body.name().strip(),body.description(),body.coverageType().name(),body.active(),id,body.providerId()));
    return id;
  }

  @Transactional
  public UUID network(UUID id, NetworkInput body) {
    dates(body.effectiveFrom(),body.effectiveUntil());
    if (body.status()==Network.UNKNOWN) throw InsuranceErrors.badRequest("Choose in-network or out-of-network.");
    touch();
    if (id==null) return db.queryForObject("""
        INSERT INTO insurance_hospital_networks(provider_id,plan_id,hospital_id,provider_hospital_reference,
          network_status,effective_from,effective_until) VALUES (?,?,?,?,?,?,?) RETURNING id
        """,UUID.class,body.providerId(),body.planId(),body.hospitalId(),body.reference().strip(),body.status().name(),
        body.effectiveFrom(),body.effectiveUntil());
    requireChanged(db.update("""
        UPDATE insurance_hospital_networks SET provider_id=?,plan_id=?,hospital_id=?,provider_hospital_reference=?,
          network_status=?,effective_from=?,effective_until=?,updated_at=now() WHERE id=?
        """,body.providerId(),body.planId(),body.hospitalId(),body.reference().strip(),body.status().name(),
        body.effectiveFrom(),body.effectiveUntil(),id));
    return id;
  }

  @Transactional
  public UUID rule(UUID id, RuleInput body) {
    dates(body.effectiveFrom(),body.effectiveUntil());
    touch();
    var values = new Object[] {body.planId(),body.specializationId(),body.mode().name(),body.percentage(),body.deductible(),
        body.copayment(),body.maximum(),body.remaining(),body.preauthorization(),body.effectiveFrom(),body.effectiveUntil(),body.active()};
    if (id==null) return db.queryForObject("""
        INSERT INTO insurance_coverage_rules(plan_id,specialization_id,consultation_mode,coverage_percentage,deductible_amount,
          copayment_percentage,maximum_coverage_amount,remaining_benefit,preauthorization_required,effective_from,effective_until,active,service_type)
        VALUES (?,?,?,?,?,?,?,?,?,?,?,?,'CONSULTATION') RETURNING id
        """,UUID.class,values);
    var updateValues = Arrays.copyOf(values,values.length+1);
    updateValues[values.length] = id;
    requireChanged(db.update("""
        UPDATE insurance_coverage_rules SET plan_id=?,specialization_id=?,consultation_mode=?,coverage_percentage=?,
          deductible_amount=?,copayment_percentage=?,maximum_coverage_amount=?,remaining_benefit=?,preauthorization_required=?,
          effective_from=?,effective_until=?,active=? WHERE id=?
        """,updateValues));
    return id;
  }

  Map<String,Object> statistics() {
    var providers = db.queryForList("""
        SELECT p.id,p.provider_name,p.active,p.simulation,
          count(e.id) AS checks,count(e.id) FILTER (WHERE e.failure_code IS NULL) AS successful,
          count(e.id) FILTER (WHERE e.failure_code IS NOT NULL) AS failed,max(e.checked_at) AS last_checked_at
        FROM insurance_providers p LEFT JOIN insurance_eligibility_checks e ON e.provider_id=p.id
        GROUP BY p.id ORDER BY p.provider_name
        """);
    var failures = db.queryForList("""
        SELECT provider_id,failure_code,count(*) AS checks FROM insurance_eligibility_checks
        WHERE failure_code IS NOT NULL GROUP BY provider_id,failure_code ORDER BY provider_id,failure_code
        """);
    var latest = db.queryForList("""
        SELECT DISTINCT ON (provider_id) provider_id,checked_at,failure_code
        FROM insurance_eligibility_checks ORDER BY provider_id,checked_at DESC,id DESC
        """);
    return Map.of("providers",providers,"failures",failures,"latestResults",latest,
        "pendingPreauthorizations",db.queryForObject("""
            SELECT count(*) FROM insurance_preauthorization_requests WHERE request_status='REQUESTED' AND expires_at>now()
            """,Long.class));
  }

  void touch() { db.update("UPDATE insurance_configuration_revision SET revision=revision+1"); }

  private static void requireChanged(int rows) { if (rows!=1) throw InsuranceErrors.missing(); }
  private static void dates(LocalDate from,LocalDate until) {
    if (until!=null && until.isBefore(from)) throw InsuranceErrors.badRequest("The effective end date precedes its start.");
  }
}
