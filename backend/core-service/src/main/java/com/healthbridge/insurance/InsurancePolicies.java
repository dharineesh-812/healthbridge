package com.healthbridge.insurance;

import static com.healthbridge.insurance.InsuranceModels.*;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.*;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class InsurancePolicies {
  private static final String POLICIES = """
      SELECT p.*, v.provider_code,v.provider_name,l.plan_name,v.simulation AS provider_simulation,
        (v.active AND l.active AND v.integration_type='SIMULATED') AS available,
        COALESCE((SELECT e.policy_verification_status FROM insurance_eligibility_checks e
          WHERE e.policy_id=p.id AND e.policy_revision=p.revision AND e.expires_at>now()
            AND e.configuration_revision=(SELECT revision FROM insurance_configuration_revision)
          ORDER BY e.checked_at DESC,e.id DESC LIMIT 1),'UNKNOWN') AS verified
      FROM patient_insurance_policies p JOIN insurance_providers v ON v.id=p.provider_id
      JOIN insurance_plans l ON l.id=p.plan_id
      """;

  private final JdbcTemplate db;
  private final InsuranceProviderRegistry registry;
  private final byte[] key;

  InsurancePolicies(JdbcTemplate db, InsuranceProviderRegistry registry,
      @Value("${HEALTHBRIDGE_INSURANCE_POLICY_KEY:${HEALTHBRIDGE_JWT_SECRET}}") String key) {
    this.db = db;
    this.registry = registry;
    this.key = Base64.getDecoder().decode(key);
    if (this.key.length < 32) throw new IllegalArgumentException("Insurance policy key must contain at least 32 bytes");
  }

  List<CatalogProvider> providers() {
    return db.query("""
        SELECT id,provider_code,provider_name,description,integration_type FROM insurance_providers
        WHERE active AND integration_type='SIMULATED' ORDER BY provider_name
        """, (r,i) -> new CatalogProvider(uuid(r,"id"), r.getString("provider_code"), r.getString("provider_name"),
        r.getString("description"), r.getString("integration_type"),
        registry.find(r.getString("provider_code")).map(InsuranceProvider::capabilities).orElse(List.of())))
        .stream().filter(provider -> !provider.capabilities().isEmpty()).toList();
  }

  List<Plan> plans(UUID provider) {
    if (providers().stream().noneMatch(p -> p.id().equals(provider))) throw InsuranceErrors.missing();
    return db.query("""
        SELECT * FROM insurance_plans WHERE provider_id=? AND active ORDER BY plan_name
        """, (r,i) -> new Plan(uuid(r,"id"), uuid(r,"provider_id"), r.getString("plan_code"), r.getString("plan_name"),
        r.getString("description"), r.getString("coverage_type")), provider);
  }

  Page<Policy> list(UUID patient, int page, int size) {
    var items = db.query(POLICIES + """
        WHERE p.patient_id=? ORDER BY p.primary_policy DESC,p.created_at DESC,p.id DESC LIMIT ? OFFSET ?
        """, (r,i) -> policy(r), patient, size+1, (long) page*size);
    return page(items,page,size);
  }

  Policy own(UUID patient, UUID id) {
    return db.query(POLICIES + " WHERE p.patient_id=? AND p.id=?", (r,i) -> policy(r), patient, id)
        .stream().findFirst().orElseThrow(InsuranceErrors::missing);
  }

  List<Candidate> candidates(UUID patient) {
    return db.query(POLICIES + """
        WHERE p.patient_id=? AND p.policy_status<>'INACTIVE' ORDER BY p.primary_policy DESC,p.created_at,p.id
        """, (r,i) -> new Candidate(policy(r),r.getLong("revision"), Scenario.valueOf(r.getString("simulation")),
        Scenario.valueOf(r.getString("provider_simulation")), r.getBoolean("available")), patient);
  }

  @Transactional
  public Policy register(UUID patient, PolicyInput input) {
    lock(patient);
    dates(input.validFrom(), input.validUntil());
    lockConfiguration();
    var providerCode = db.query("""
        SELECT v.provider_code FROM insurance_providers v JOIN insurance_plans l ON l.provider_id=v.id
        WHERE v.id=? AND l.id=? AND v.active AND l.active AND v.integration_type='SIMULATED'
        """, (r,i) -> r.getString(1), input.providerId(), input.planId()).stream().findFirst()
        .orElseThrow(() -> InsuranceErrors.badRequest("Choose an active plan from the selected provider."));
    var number = input.policyNumber().strip().toUpperCase(Locale.ROOT);
    if (!registry.require(providerCode,true).acceptsNumber(number)) {
      throw InsuranceErrors.badRequest("Enter a synthetic policy number in the selected provider’s format.");
    }
    if (candidates(patient).size() >= 12) throw InsuranceErrors.conflict("Deactivate a policy before adding another. The active policy limit is 12.");
    String fixture = number.split("-")[1];
    var id = UUID.randomUUID();
    if (input.primaryPolicy()) clearPrimary(patient);
    db.update("""
        INSERT INTO patient_insurance_policies(id,patient_id,provider_id,plan_id,protected_policy_number,
          masked_policy_number,simulation,policyholder_name,relationship_to_policyholder,valid_from,valid_until,primary_policy)
        VALUES (?,?,?,?,?,?,?,?,?,?,?,?)
        """, id, patient, input.providerId(), input.planId(), fingerprint(number), "•••• " + number.substring(number.length()-4),
        fixture.equals("OK") ? Scenario.NORMAL.name() : fixture, input.policyholderName().strip(),
        input.relationship().name(), input.validFrom(), input.validUntil(), input.primaryPolicy());
    return own(patient,id);
  }

  @Transactional
  public Policy update(UUID patient, UUID id, PolicyUpdate input) {
    lock(patient);
    requireActive(patient,id);
    dates(input.validFrom(),input.validUntil());
    db.update("""
        UPDATE patient_insurance_policies SET policyholder_name=?,relationship_to_policyholder=?,valid_from=?,valid_until=?,
          revision=revision+1,updated_at=now() WHERE id=? AND patient_id=?
        """, input.policyholderName().strip(), input.relationship().name(), input.validFrom(), input.validUntil(), id, patient);
    return own(patient,id);
  }

  @Transactional
  public Policy primary(UUID patient, UUID id) {
    lock(patient);
    if (requireActive(patient,id).primaryPolicy()) return own(patient,id);
    clearPrimary(patient);
    db.update("UPDATE patient_insurance_policies SET primary_policy=true,updated_at=now() WHERE id=? AND patient_id=?", id, patient);
    return own(patient,id);
  }

  @Transactional
  public Policy deactivate(UUID patient, UUID id) {
    lock(patient);
    own(patient,id);
    db.update("""
        UPDATE patient_insurance_policies SET primary_policy=false,policy_status='INACTIVE',revision=revision+1,updated_at=now()
        WHERE id=? AND patient_id=? AND policy_status<>'INACTIVE'
        """,id,patient);
    return own(patient,id);
  }

  void lock(UUID patient) {
    if (db.queryForList("""
        SELECT id FROM users WHERE id=? AND status='ACTIVE' AND role='PATIENT' FOR NO KEY UPDATE
        """,UUID.class,patient).isEmpty()) throw InsuranceErrors.missing();
  }

  long lockConfiguration() {
    return db.queryForObject("SELECT revision FROM insurance_configuration_revision FOR SHARE", Long.class);
  }

  private Policy requireActive(UUID patient, UUID id) {
    var current = own(patient,id);
    if (current.policyStatus().equals("INACTIVE")) throw InsuranceErrors.conflict("This policy is inactive.");
    return current;
  }

  private void clearPrimary(UUID patient) {
    db.update("UPDATE patient_insurance_policies SET primary_policy=false,updated_at=now() WHERE patient_id=? AND primary_policy", patient);
  }

  private static void dates(LocalDate from, LocalDate until) {
    if (until.isBefore(from) || from.getYear()<1900 || until.getYear()>9999)
      throw InsuranceErrors.badRequest("Enter a valid policy date range.");
  }

  private String fingerprint(String number) {
    try {
      var hmac = Mac.getInstance("HmacSHA256");
      hmac.init(new SecretKeySpec(key,"HmacSHA256"));
      return HexFormat.of().formatHex(hmac.doFinal(("healthbridge-insurance-policy:" + number).getBytes(StandardCharsets.UTF_8)));
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException("Cannot protect synthetic policy identifier", e);
    }
  }

  static UUID uuid(ResultSet row, String field) throws SQLException { return row.getObject(field,UUID.class); }
  static OffsetDateTime time(ResultSet row, String field) throws SQLException { return row.getObject(field,OffsetDateTime.class); }

  static <T> Page<T> page(List<T> items,int page,int size) {
    return new Page<>(List.copyOf(items.subList(0,Math.min(items.size(),size))),page,size,items.size()>size);
  }

  private static Policy policy(ResultSet r) throws SQLException {
    return new Policy(uuid(r,"id"),uuid(r,"provider_id"),uuid(r,"plan_id"),r.getString("provider_code"),
        r.getString("provider_name"),r.getString("plan_name"),r.getString("masked_policy_number"),
        r.getString("policyholder_name"),Relationship.valueOf(r.getString("relationship_to_policyholder")),
        r.getObject("valid_from",LocalDate.class),r.getObject("valid_until",LocalDate.class),
        r.getString("policy_status"),r.getBoolean("primary_policy"),
        PolicyVerification.valueOf(r.getString("verified")));
  }
}
