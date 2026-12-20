package com.healthbridge.discovery;

import java.util.UUID;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@Profile("dev & !split-core")
@Order(100)
class DevelopmentProviders implements ApplicationRunner {
  private final JdbcTemplate db;
  private final BCryptPasswordEncoder encoder;

  DevelopmentProviders(JdbcTemplate db, BCryptPasswordEncoder encoder) {
    this.db = db;
    this.encoder = encoder;
  }

  @Override
  @Transactional
  public void run(ApplicationArguments args) {
    UUID doctor = UUID.fromString("00110000-0000-4000-8000-000000000001");
    UUID hospital = UUID.fromString("00110000-0000-4000-8000-000000000002");
    UUID aff = UUID.fromString("00110000-0000-4000-8000-000000000003");
    if (db.update(
            "insert into users(id,email,password_hash,role,status)"
                + " values(?,'synthetic-provider@example.test',?,'DOCTOR','ACTIVE') on conflict(id)"
                + " do nothing",
            doctor,
            encoder.encode(UUID.randomUUID().toString()))
        == 0) return;
    db.update(
        "insert into"
            + " doctor_profiles(user_id,full_name,specialization,registration_number,experience_years,verification_status,languages)"
            + " values(?,'Dr. Mira Example','General"
            + " Medicine','SYNTHETIC-DEV-01',8,'APPROVED','English, Tamil')",
        doctor);
    db.update(
        "insert into doctor_specializations select ?,id from specializations where name='General"
            + " Medicine' on conflict do nothing",
        doctor);
    db.update(
        "insert into hospitals(id,name,city,address,zone,verification_status) values(?,'Example"
            + " Community Hospital','Chennai','10 Example Road','Asia/Kolkata','APPROVED')",
        hospital);
    db.update(
        "insert into"
            + " doctor_hospital_affiliations(id,doctor_id,hospital_id,fee,mode,verification_status)"
            + " values(?,?,?,500,'BOTH','APPROVED')",
        aff,
        doctor,
        hospital);
    db.update(
        "insert into doctor_schedules(affiliation_id,weekday,start_time,end_time,duration_minutes)"
            + " values(?,1,'09:00','12:00',30)",
        aff);
  }
}
