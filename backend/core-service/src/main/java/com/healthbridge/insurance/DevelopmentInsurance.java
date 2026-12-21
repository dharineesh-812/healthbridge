package com.healthbridge.insurance;

import static com.healthbridge.insurance.InsuranceModels.*;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.*;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@Profile("dev & !split-core")
@Order(Integer.MAX_VALUE)
class DevelopmentInsurance implements ApplicationRunner {
  private static final UUID HOSPITAL = UUID.fromString("00110000-0000-4000-8000-000000000002");
  private static final UUID DOCTOR = UUID.fromString("00110000-0000-4000-8000-000000000001");
  private static final UUID OUTSIDE = UUID.fromString("00110000-0000-4000-8000-000000000014");
  private static final UUID OUTSIDE_AFFILIATION = UUID.fromString("00110000-0000-4000-8000-000000000015");
  private static final UUID PATIENT = UUID.fromString("00110000-0000-4000-8000-000000000016");
  private final JdbcTemplate db;
  private final InsurancePolicies policies;
  private final BCryptPasswordEncoder encoder;
  private final String password;
  private final boolean seedOutsideHospital;

  DevelopmentInsurance(JdbcTemplate db, InsurancePolicies policies, BCryptPasswordEncoder encoder,
      @Value("${HEALTHBRIDGE_INSURANCE_DEMO_PASSWORD:}") String password,
      @Value("${HEALTHBRIDGE_INSURANCE_SEED_OUTSIDE_HOSPITAL:false}") boolean seedOutsideHospital) {
    this.db = db;
    this.policies = policies;
    this.encoder = encoder;
    this.password = password;
    this.seedOutsideHospital = seedOutsideHospital;
  }

  @Override
  @Transactional
  public void run(ApplicationArguments args) {
    if (seedOutsideHospital) seedOutsideHospital();
    db.queryForObject("SELECT revision FROM insurance_configuration_revision FOR UPDATE",Long.class);
    UUID care = provider("CARESHIELD","CareShield Insurance");
    UUID medi = provider("MEDISECURE","MediSecure Insurance");
    UUID health = provider("HEALTHGUARD","HealthGuard Insurance");
    UUID simple = plan(care,"ESSENTIAL","Essential","STANDARD");
    UUID plus = plan(care,"PLUS","Plus","STANDARD");
    UUID standard = plan(medi,"STANDARD","Standard","STANDARD");
    UUID economy = plan(medi,"ECONOMY","Economy","STANDARD");
    UUID approval = plan(health,"PREAUTH","Preauthorization","PREAUTH_APPROVE");
    UUID rejected = plan(health,"REVIEW","Review demo","PREAUTH_REJECT");
    UUID expired = plan(health,"EXPIRY","Expiry demo","PREAUTH_EXPIRE");
    network(care,null,HOSPITAL,"CS-EXAMPLE","IN_NETWORK");
    network(medi,null,HOSPITAL,"MS-EXAMPLE","IN_NETWORK");
    network(health,null,HOSPITAL,"HG-EXAMPLE","IN_NETWORK");
    network(care,null,OUTSIDE,"CS-RIVERSIDE","OUT_OF_NETWORK");
    network(care,plus,OUTSIDE,"CS-RIVERSIDE","IN_NETWORK");
    rule(simple,"BOTH",80,0,0,800,4000,false);
    rule(plus,"BOTH",100,0,0,1500,5000,false);
    rule(standard,"BOTH",80,100,10,1200,900,false);
    rule(economy,"IN_PERSON",70,150,20,400,300,false);
    rule(approval,"BOTH",90,30,5,600,700,true);
    rule(rejected,"BOTH",90,30,5,600,700,true);
    rule(expired,"BOTH",90,30,5,600,700,true);
    if (!password.isBlank()) seedPatient(care,simple,medi,standard,health,approval);
  }

  private void seedOutsideHospital() {
    db.update("""
        INSERT INTO hospitals(id,name,city,address,zone,verification_status)
        VALUES (?,'Example Riverside Hospital','Chennai','11 Example Road','Asia/Kolkata','APPROVED')
        ON CONFLICT (id) DO NOTHING
        """,OUTSIDE);
    int affiliation = db.update("""
        INSERT INTO doctor_hospital_affiliations(id,doctor_id,hospital_id,fee,mode,verification_status)
        SELECT ?,user_id,?,700,'IN_PERSON','APPROVED' FROM doctor_profiles WHERE user_id=?
        ON CONFLICT (doctor_id,hospital_id) DO NOTHING
        """,OUTSIDE_AFFILIATION,OUTSIDE,DOCTOR);
    if (affiliation>0) db.update("""
        INSERT INTO doctor_schedules(affiliation_id,weekday,start_time,end_time,duration_minutes)
        VALUES (?,2,'09:00','12:00',30)
        """,OUTSIDE_AFFILIATION);
  }

  private UUID provider(String code,String name) {
    changed(db.update("""
        INSERT INTO insurance_providers(provider_code,provider_name,description)
        VALUES (?,?,'Fictional provider for simulated eligibility demonstrations.') ON CONFLICT (provider_code) DO NOTHING
        """,code,name));
    return db.queryForObject("SELECT id FROM insurance_providers WHERE provider_code=?",UUID.class,code);
  }

  private UUID plan(UUID provider,String code,String name,String type) {
    changed(db.update("""
        INSERT INTO insurance_plans(provider_id,plan_code,plan_name,coverage_type) VALUES (?,?,?,?)
        ON CONFLICT (provider_id,plan_code) DO NOTHING
        """,provider,code,name,type));
    return db.queryForObject("SELECT id FROM insurance_plans WHERE provider_id=? AND plan_code=?",UUID.class,provider,code);
  }

  private void network(UUID provider,UUID plan,UUID hospital,String reference,String status) {
    changed(db.update("""
        INSERT INTO insurance_hospital_networks(provider_id,plan_id,hospital_id,provider_hospital_reference,network_status,effective_from)
        SELECT ?,?,id,?,?,DATE '2020-01-01' FROM hospitals WHERE id=? ON CONFLICT DO NOTHING
        """,provider,plan,reference,status,hospital));
  }

  private void rule(UUID plan,String mode,int percentage,int deductible,int copayment,int maximum,int remaining,boolean authorization) {
    changed(db.update("""
        INSERT INTO insurance_coverage_rules(plan_id,service_type,consultation_mode,coverage_percentage,deductible_amount,
          copayment_percentage,maximum_coverage_amount,remaining_benefit,preauthorization_required,effective_from)
        VALUES (?,'CONSULTATION',?,?,?,?,?,?,?,DATE '2020-01-01') ON CONFLICT DO NOTHING
        """,plan,mode,percentage,deductible,copayment,maximum,remaining,authorization));
  }

  private void changed(int inserted) {
    if (inserted>0) db.update("UPDATE insurance_configuration_revision SET revision=revision+1");
  }

  private void seedPatient(UUID care,UUID simple,UUID medi,UUID standard,UUID health,UUID approval) {
    if (db.update("""
        INSERT INTO users(id,email,password_hash,role,status)
        VALUES (?,'insurance-demo@example.test',?,'PATIENT','ACTIVE') ON CONFLICT DO NOTHING
        """,PATIENT,encoder.encode(password))==0) return;
    db.update("INSERT INTO patient_profiles(user_id,full_name) VALUES (?,'Insurance Example')",PATIENT);
    seedPolicy(care,simple,"CS-OK-DEMO0001",true);
    seedPolicy(medi,standard,"MS-OK-DEMO0002",false);
    seedPolicy(health,approval,"HG-OK-DEMO0003",false);
    seedPolicy(care,simple,"CS-EXPIRED-DEMO0004",false);
    seedPolicy(medi,standard,"MS-INVALID-DEMO0005",false);
    seedPolicy(health,approval,"HG-TIMEOUT-DEMO0006",false);
  }

  private void seedPolicy(UUID provider,UUID plan,String number,boolean primary) {
    policies.register(PATIENT,new PolicyInput(provider,plan,number,"Insurance Example",Relationship.SELF,
        LocalDate.of(2020,1,1),LocalDate.of(2099,12,31),primary));
  }
}
