package com.healthbridge.oauth.identity;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "users")
public class IdentityAccount {
  @Id @Column(columnDefinition = "char(36)", length = 36)
  String id;
  @Column(nullable = false, length = 254)
  String email;
  @Column(name = "password_hash", nullable = false, length = 100)
  String passwordHash;
  @Column(nullable = false, length = 20)
  String role;
  @Column(nullable = false, length = 20)
  String status;
  @Column(name = "identity_version", nullable = false)
  long identityVersion;
  @Column(name = "created_at", nullable = false)
  Instant createdAt;
  @Column(name = "updated_at", nullable = false)
  Instant updatedAt;

  protected IdentityAccount() {}

  IdentityAccount(String id, String email, String passwordHash, String role, Instant now) {
    this.id = id;
    this.email = email;
    this.passwordHash = passwordHash;
    this.role = role;
    status = "ACTIVE";
    identityVersion = 1;
    createdAt = now;
    updatedAt = now;
  }

  public String id() { return id; }
  public String role() { return role; }
  public String email() { return email; }
  public long identityVersion() { return identityVersion; }
  public boolean active() { return "ACTIVE".equals(status); }
}
