package com.healthbridge.identity;

import jakarta.persistence.*;
import java.util.UUID;

@Entity
@Table(name = "users")
public class Account {
  @Id UUID id;
  String email;

  @Column(name = "password_hash")
  String passwordHash;

  String role;
  String status;

  protected Account() {}

  Account(String email, String hash, String role) {
    this.id = UUID.randomUUID();
    this.email = email;
    this.passwordHash = hash;
    this.role = role;
    this.status = "ACTIVE";
  }
}
