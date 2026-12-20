package com.healthbridge.identity;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.security.Principal;
import java.util.*;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@Profile("split-core")
@RequestMapping("/api/v1")
class CoreIdentityApi {
  record Decision(@NotBlank String status) {}
  private final CoreProfiles profiles;
  CoreIdentityApi(CoreProfiles profiles) { this.profiles=profiles; }

  @GetMapping("/auth/me")
  Map<String,Object> me(Principal principal) { return profiles.me(UUID.fromString(principal.getName())); }

  @GetMapping("/auth/csrf")
  Map<String,String> csrf(CsrfToken token) { return Map.of("token",token.getToken()); }

  @GetMapping("/{role:patients|doctors|researchers}/me")
  Object profile(Principal principal,@PathVariable String role) {
    var me=me(principal);
    if (!role.equals(me.get("role").toString().toLowerCase(Locale.ROOT)+"s"))
      throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    return me.get("profile");
  }

  @PutMapping("/{role:patients|doctors|researchers}/me")
  void edit(Principal principal,@PathVariable String role,@Valid @RequestBody IdentityService.Profile profile) {
    profiles.save(UUID.fromString(principal.getName()),role.substring(0,role.length()-1).toUpperCase(Locale.ROOT),profile);
  }

  @GetMapping("/admin/verifications")
  Object verifications(@RequestParam(defaultValue="0") @Min(0) int page,
      @RequestParam(defaultValue="25") @Min(1) @Max(100) int size,
      @RequestParam(defaultValue="") @Size(max=120) String search) {
    return profiles.pending(page,size,search.strip());
  }

  @PatchMapping("/admin/{collection:doctors|researchers}/{id}/verification")
  void moderate(Principal principal,@PathVariable String collection,@PathVariable UUID id,@Valid @RequestBody Decision decision) {
    profiles.verify(UUID.fromString(principal.getName()),collection,id,decision.status());
  }
}

@Service
@Profile("split-core")
@Transactional
class CoreProfiles {
  private final JdbcTemplate db;
  CoreProfiles(JdbcTemplate db) { this.db=db; }

  @Transactional(readOnly=true)
  public Map<String,Object> me(UUID id) {
    var account=db.queryForList("SELECT id,email,role,status FROM users WHERE id=? AND status='ACTIVE'",id)
        .stream().findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
    String role=account.get("role").toString();
    var result=new LinkedHashMap<String,Object>(account);
    var profile=role.equals("ADMIN") ? Map.<String,Object>of() : db.queryForList(
        "SELECT * FROM "+IdentityService.table(role)+" WHERE user_id=?",id).stream().findFirst().orElse(Map.of());
    result.put("profile",profile);
    result.put("onboardingRequired",!role.equals("ADMIN") && profile.isEmpty());
    return result;
  }

  public void save(UUID id,String role,IdentityService.Profile p) {
    var current=db.queryForList("SELECT role FROM users WHERE id=? AND status='ACTIVE' FOR NO KEY UPDATE",id)
        .stream().findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
    if (!role.equals(current.get("role"))) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    switch (role) {
      case "PATIENT" -> db.update("""
          INSERT INTO patient_profiles(user_id,full_name,date_of_birth,phone,city) VALUES (?,?,?,?,?)
          ON CONFLICT (user_id) DO UPDATE SET full_name=excluded.full_name,date_of_birth=excluded.date_of_birth,
            phone=excluded.phone,city=excluded.city
          """,id,p.fullName(),p.dateOfBirth(),p.phone(),p.city());
      case "DOCTOR" -> db.update("""
          INSERT INTO doctor_profiles(user_id,full_name,specialization,registration_number,experience_years)
          VALUES (?,?,?,?,?) ON CONFLICT (user_id) DO UPDATE SET
            verification_status=CASE WHEN (doctor_profiles.specialization,doctor_profiles.registration_number,doctor_profiles.full_name)
              IS DISTINCT FROM (excluded.specialization,excluded.registration_number,excluded.full_name) THEN 'PENDING'
              ELSE doctor_profiles.verification_status END,
            full_name=excluded.full_name,specialization=excluded.specialization,registration_number=excluded.registration_number,
            experience_years=excluded.experience_years
          """,id,p.fullName(),IdentityService.required(p.specialization()),IdentityService.required(p.registrationNumber()),
          Objects.requireNonNullElse(p.experienceYears(),0));
      case "RESEARCHER" -> db.update("""
          INSERT INTO researcher_profiles(user_id,full_name,institution,research_domain) VALUES (?,?,?,?)
          ON CONFLICT (user_id) DO UPDATE SET verification_status=CASE WHEN
            (researcher_profiles.institution,researcher_profiles.research_domain,researcher_profiles.full_name)
              IS DISTINCT FROM (excluded.institution,excluded.research_domain,excluded.full_name) THEN 'PENDING'
              ELSE researcher_profiles.verification_status END,
            full_name=excluded.full_name,institution=excluded.institution,research_domain=excluded.research_domain
          """,id,p.fullName(),IdentityService.required(p.institution()),IdentityService.required(p.researchDomain()));
      default -> throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    }
  }

  @Transactional(readOnly=true)
  public List<Map<String,Object>> pending(int page,int size,String search) {
    return db.queryForList("""
        SELECT u.id,u.email,u.role,u.status,coalesce(d.full_name,r.full_name) AS full_name,
          coalesce(d.verification_status,r.verification_status) AS verification_status,
          d.registration_number,d.specialization,d.qualifications,r.institution,r.research_domain
        FROM users u LEFT JOIN doctor_profiles d ON d.user_id=u.id LEFT JOIN researcher_profiles r ON r.user_id=u.id
        WHERE coalesce(d.verification_status,r.verification_status)='PENDING' AND u.role IN ('DOCTOR','RESEARCHER')
          AND (?='' OR strpos(lower(u.email),lower(?))>0 OR strpos(lower(u.role),lower(?))>0
            OR strpos(lower(coalesce(d.full_name,r.full_name,'')),lower(?))>0)
        ORDER BY u.created_at,u.id LIMIT ? OFFSET ?
        """,search,search,search,search,size,(long)page*size);
  }

  public void verify(UUID actor,String collection,UUID subject,String status) {
    if (!Set.of("APPROVED","REJECTED").contains(status)) throw IdentityService.bad("Invalid verification decision");
    String table=collection.equals("doctors")?"doctor_profiles":"researcher_profiles";
    if (db.update("UPDATE "+table+" SET verification_status=? WHERE user_id=?",status,subject)!=1)
      throw new ResponseStatusException(HttpStatus.NOT_FOUND);
    db.update("INSERT INTO administrator_actions(actor,subject,action) VALUES (?,?,?)",actor,subject,status);
  }
}
