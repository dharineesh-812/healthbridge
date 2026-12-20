package com.healthbridge.identity;

import jakarta.validation.constraints.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.*;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@org.springframework.context.annotation.Profile("!split-core")
@Transactional
class IdentityService {
  record Profile(
      @NotBlank @Size(max = 120) String fullName,
      @PastOrPresent LocalDate dateOfBirth,
      @Size(max = 32) String phone,
      @Size(max = 120) String city,
      @Size(max = 120) String specialization,
      @Size(max = 120) String registrationNumber,
      @Min(0) @Max(80) Integer experienceYears,
      @Size(max = 120) String institution,
      @Size(max = 120) String researchDomain) {}

  record Session(String accessToken, String refreshToken) {}

  final Accounts accounts;
  final JdbcTemplate db;
  final BCryptPasswordEncoder passwords;
  final TokenService tokens;
  final String dummyHash;

  IdentityService(
      Accounts accounts, JdbcTemplate db, BCryptPasswordEncoder passwords, TokenService tokens) {
    this.accounts = accounts;
    this.db = db;
    this.passwords = passwords;
    this.tokens = tokens;
    dummyHash = passwords.encode(UUID.randomUUID().toString());
  }

  static ResponseStatusException bad(String message) {
    return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
  }

  static ResponseStatusException denied() {
    return new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid credentials or session");
  }

  static String required(String value) {
    if (value == null || value.isBlank()) throw bad("Complete the required profile fields");
    return value.trim();
  }

  static String table(String role) {
    return switch (role) {
      case "PATIENT" -> "patient_profiles";
      case "DOCTOR" -> "doctor_profiles";
      case "RESEARCHER" -> "researcher_profiles";
      default -> throw bad("Unsupported profile role");
    };
  }

  Account create(String email, String password, String role) {
    if (password.length() < 12 || password.getBytes(StandardCharsets.UTF_8).length > 72)
      throw bad("Use at least 12 characters and at most 72 UTF-8 bytes for the password");
    return accounts.saveAndFlush(
        new Account(email.trim().toLowerCase(Locale.ROOT), passwords.encode(password), role));
  }

  public void register(String role, String email, String password, Profile profile) {
    table(role);
    var u = create(email, password, role);
    switch (role) {
      case "PATIENT" ->
          db.update(
              "insert into patient_profiles(user_id,full_name,date_of_birth,phone,city) values"
                  + " (?,?,?,?,?)",
              u.id,
              profile.fullName(),
              profile.dateOfBirth(),
              profile.phone(),
              profile.city());
      case "DOCTOR" ->
          db.update(
              "insert into"
                  + " doctor_profiles(user_id,full_name,specialization,registration_number,experience_years)"
                  + " values (?,?,?,?,?)",
              u.id,
              profile.fullName(),
              required(profile.specialization()),
              required(profile.registrationNumber()),
              Objects.requireNonNullElse(profile.experienceYears(), 0));
      case "RESEARCHER" ->
          db.update(
              "insert into researcher_profiles(user_id,full_name,institution,research_domain)"
                  + " values (?,?,?,?)",
              u.id,
              profile.fullName(),
              required(profile.institution()),
              required(profile.researchDomain()));
    }
  }

  public Map<String, Object> me(UUID id) {
    Account u = accounts.findById(id).orElseThrow(IdentityService::denied);
    return Map.of(
        "id",
        id,
        "email",
        u.email,
        "role",
        u.role,
        "status",
        u.status,
        "profile",
        u.role.equals("ADMIN")
            ? Map.of()
            : db.queryForMap("select * from " + table(u.role) + " where user_id=?", id));
  }

  public void edit(UUID id, String role, Profile p) {
    var u = accounts.findById(id).orElseThrow(IdentityService::denied);
    if (!role.equals(u.role)) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    switch (role) {
      case "PATIENT" ->
          db.update(
              "update patient_profiles set full_name=?,date_of_birth=?,phone=?,city=? where"
                  + " user_id=?",
              p.fullName(),
              p.dateOfBirth(),
              p.phone(),
              p.city(),
              id);
      case "DOCTOR" ->
          db.update(
              "update doctor_profiles set verification_status=case when"
                  + " (specialization,registration_number,full_name) is distinct from (?,?,?) then"
                  + " 'PENDING' else verification_status"
                  + " end,full_name=?,specialization=?,registration_number=?,experience_years=?"
                  + " where user_id=?",
              required(p.specialization()),
              required(p.registrationNumber()),
              p.fullName(),
              p.fullName(),
              p.specialization(),
              p.registrationNumber(),
              Objects.requireNonNullElse(p.experienceYears(), 0),
              id);
      case "RESEARCHER" ->
          db.update(
              "update researcher_profiles set verification_status=case when"
                  + " (institution,research_domain,full_name) is distinct from (?,?,?) then"
                  + " 'PENDING' else verification_status"
                  + " end,full_name=?,institution=?,research_domain=? where user_id=?",
              required(p.institution()),
              required(p.researchDomain()),
              p.fullName(),
              p.fullName(),
              p.institution(),
              p.researchDomain(),
              id);
    }
  }

  public Session login(String email, String password) {
    var user = accounts.findByEmail(email.trim().toLowerCase(Locale.ROOT));
    boolean valid = passwords.matches(password, user.map(u -> u.passwordHash).orElse(dummyHash));
    if (!valid || user.isEmpty() || !user.get().status.equals("ACTIVE")) throw denied();
    return issue(user.get());
  }

  private Session issue(Account u) {
    var refresh = tokens.issue(u, "refresh", Duration.ofDays(7));
    db.update(
        "insert into refresh_tokens(id,user_id,token_hash,expires_at) values (?,?,?,now()+interval"
            + " '7 days')",
        UUID.randomUUID(),
        u.id,
        hash(refresh));
    return new Session(tokens.issue(u, "access", Duration.ofMinutes(10)), refresh);
  }

  private String hash(String value) {
    try {
      return HexFormat.of()
          .formatHex(
              MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  public Session rotate(String value) {
    if (value == null) throw denied();
    var id = UUID.fromString(tokens.decode(value, "refresh").getSubject());
    if (db.update(
            "update refresh_tokens set revoked=true where token_hash=? and user_id=? and not"
                + " revoked and expires_at>now()",
            hash(value),
            id)
        != 1) throw denied();
    return issue(
        accounts
            .findById(id)
            .filter(u -> u.status.equals("ACTIVE"))
            .orElseThrow(IdentityService::denied));
  }

  public void logout(String value) {
    if (value != null)
      db.update("update refresh_tokens set revoked=true where token_hash=?", hash(value));
  }

  public List<Map<String, Object>> list(boolean pending, int page, int size, String search) {
    return db.queryForList(
        """
select u.id,u.email,u.role,u.status,coalesce(d.full_name,r.full_name,p.full_name) as full_name,
coalesce(d.verification_status,r.verification_status) as verification_status,
d.registration_number,d.specialization,d.qualifications,r.institution,r.research_domain from users u
left join doctor_profiles d on d.user_id=u.id left join researcher_profiles r on r.user_id=u.id
left join patient_profiles p on p.user_id=u.id
where (not ? or coalesce(d.verification_status,r.verification_status)='PENDING')
  and (? = '' or strpos(lower(u.email), lower(?)) > 0 or strpos(lower(u.role), lower(?)) > 0
       or strpos(lower(coalesce(d.full_name,r.full_name,p.full_name,'')), lower(?)) > 0)
order by u.created_at,u.id limit ? offset ?
""",
        pending, search, search, search, search,
        size,
        (long) page * size);
  }

  public void moderate(UUID actor, String collection, UUID subject, String status) {
    int count =
        switch (collection) {
          case "users" -> {
            if (!Set.of("ACTIVE", "DISABLED").contains(status) || actor.equals(subject))
              throw bad("Invalid account change");
            if (status.equals("DISABLED"))
              db.update("update refresh_tokens set revoked=true where user_id=?", subject);
            yield db.update(
                "update users set status=?,updated_at=now() where id=? and role<>'ADMIN'",
                status,
                subject);
          }
          case "doctors", "researchers" -> {
            if (!Set.of("APPROVED", "REJECTED").contains(status))
              throw bad("Invalid verification decision");
            yield db.update(
                "update "
                    + (collection.equals("doctors") ? "doctor_profiles" : "researcher_profiles")
                    + " set verification_status=? where user_id=?",
                status,
                subject);
          }
          default -> throw bad("Invalid collection");
        };
    if (count != 1) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
    db.update(
        "insert into administrator_actions(actor,subject,action) values (?,?,?)",
        actor,
        subject,
        status);
  }
}
