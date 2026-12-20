package com.healthbridge.oauth.identity;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Locale;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

@Service
public class IdentityService implements UserDetailsService {
  public record Identity(String id, String email, String role, String status, long identityVersion) {}
  public record Event(int schemaVersion, String eventId, String eventType, String userId, String email,
                      String role, String accountStatus, long identityVersion, String occurredAt,
                      String correlationId) {}

  private static final Set<String> PUBLIC_ROLES = Set.of("PATIENT", "DOCTOR", "RESEARCHER");
  private final IdentityAccounts accounts;
  private final JdbcTemplate db;
  private final PasswordEncoder passwords;
  private final ObjectMapper json;

  public IdentityService(IdentityAccounts accounts, JdbcTemplate db, PasswordEncoder passwords, ObjectMapper json) {
    this.accounts = accounts;
    this.db = db;
    this.passwords = passwords;
    this.json = json;
  }

  static String normalized(String email) { return email.strip().toLowerCase(Locale.ROOT); }

  @Override
  @Transactional(readOnly = true)
  public UserDetails loadUserByUsername(String email) {
    var account = accounts.findByEmail(normalized(email))
        .orElseThrow(() -> new UsernameNotFoundException("Invalid credentials"));
    return User.withUsername(account.id).password(account.passwordHash).roles(account.role)
        .disabled(!account.active()).build();
  }

  @Transactional
  public Identity register(String email, String password, String role) {
    if (!PUBLIC_ROLES.contains(role)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported account role");
    return create(email, password, role);
  }

  @Transactional
  public void provisionAdministrator(String email, String password) {
    var existing = accounts.findByEmail(normalized(email));
    if (existing.isPresent()) {
      if (!"ADMIN".equals(existing.get().role)) throw new IllegalStateException("Administrator email already registered");
      return;
    }
    create(email, password, "ADMIN");
  }

  private Identity create(String email, String password, String role) {
    if (password.length() < 12 || password.getBytes(StandardCharsets.UTF_8).length > 72)
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Use at least 12 characters and at most 72 UTF-8 bytes");
    String normalized = normalized(email);
    if (accounts.findByEmail(normalized).isPresent())
      throw new ResponseStatusException(HttpStatus.CONFLICT, "Account already registered");
    var account = accounts.saveAndFlush(new IdentityAccount(UUID.randomUUID().toString(), normalized,
        passwords.encode(password), role, Instant.now()));
    emit(account, "USER_REGISTERED");
    db.update("INSERT INTO identity_audit(actor_id,subject_id,action) VALUES (?,?,?)",account.id,account.id,"REGISTERED");
    return view(account);
  }

  @Transactional
  public void auditSession(String subject, String action) {
    if (!Set.of("LOGIN_SUCCEEDED","LOGOUT").contains(action)) throw new IllegalArgumentException("Unsupported session audit action");
    db.update("INSERT INTO identity_audit(actor_id,subject_id,action) VALUES (?,?,?)",subject,subject,action);
  }

  @Transactional(readOnly = true)
  public Identity identity(String id) {
    return view(accounts.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED)));
  }

  @Transactional(readOnly=true)
  public List<Map<String,Object>> list(String actor,int page,int size,String search) {
    accounts.findById(actor).filter(a -> a.active() && "ADMIN".equals(a.role))
        .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN));
    return db.queryForList("""
        SELECT id,email,role,status FROM users
        WHERE ?='' OR LOCATE(LOWER(?),LOWER(email))>0 OR LOCATE(LOWER(?),LOWER(role))>0
        ORDER BY created_at,id LIMIT ? OFFSET ?
        """,search,search,search,size,(long)page*size);
  }

  @Transactional
  public Identity changeStatus(String actor, String subject, String status) {
    if (actor.equals(subject) || !Set.of("ACTIVE", "DISABLED").contains(status))
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid account change");
    var administrator = accounts.lockAccount(actor).filter(a -> a.active() && "ADMIN".equals(a.role))
        .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN));
    var account = accounts.lockAccount(subject).filter(a -> !"ADMIN".equals(a.role))
        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    if (account.status.equals(status)) return view(account);
    account.status = status;
    account.identityVersion++;
    account.updatedAt = Instant.now();
    accounts.saveAndFlush(account);
    if (!account.active()) db.update("DELETE FROM oauth2_authorization WHERE principal_name=?", subject);
    emit(account, account.active() ? "USER_ACCOUNT_REACTIVATED" : "USER_ACCOUNT_SUSPENDED");
    db.update("INSERT INTO identity_audit(actor_id,subject_id,action) VALUES (?,?,?)", administrator.id, subject, status);
    return view(account);
  }

  @Transactional
  public void changePassword(String subject, String currentPassword, String newPassword) {
    var account = accounts.lockAccount(subject).filter(IdentityAccount::active)
        .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
    if (currentPassword.getBytes(StandardCharsets.UTF_8).length > 72
        || !passwords.matches(currentPassword, account.passwordHash))
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Current password is incorrect");
    if (newPassword.length() < 12 || newPassword.getBytes(StandardCharsets.UTF_8).length > 72
        || passwords.matches(newPassword, account.passwordHash))
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a different password of at least 12 characters and at most 72 UTF-8 bytes");
    account.passwordHash = passwords.encode(newPassword);
    account.identityVersion++;
    account.updatedAt = Instant.now();
    accounts.saveAndFlush(account);
    db.update("DELETE FROM oauth2_authorization WHERE principal_name=?", subject);
    emit(account, "USER_ACCOUNT_UPDATED");
    db.update("INSERT INTO identity_audit(actor_id,subject_id,action) VALUES (?,?,?)", subject, subject, "PASSWORD_CHANGED");
  }

  private void emit(IdentityAccount account, String type) {
    String id = UUID.randomUUID().toString();
    String correlation=org.slf4j.MDC.get("correlationId");
    var event = new Event(1, id, type, account.id, account.email, account.role, account.status,
        account.identityVersion, account.updatedAt.toString(), correlation==null ? UUID.randomUUID().toString() : correlation);
    db.update("INSERT INTO identity_outbox(id,user_id,identity_version,event_type,payload) VALUES (?,?,?,?,?)",
        id, account.id, account.identityVersion, type, json.writeValueAsString(event));
  }

  private static Identity view(IdentityAccount account) {
    return new Identity(account.id, account.email, account.role, account.status, account.identityVersion);
  }
}
