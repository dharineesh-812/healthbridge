package com.healthbridge.identity;

import static org.junit.jupiter.api.Assertions.*;

import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.BadJwtException;

class IdentityTest {
  @Test
  void tokenPurposesAreIsolated() {
    var tokens = new TokenService(Base64.getEncoder().encodeToString(new byte[32]));
    var account = new Account("a@example.test", "unused", "PATIENT");
    var refresh = tokens.issue(account, "refresh", java.time.Duration.ofDays(1));
    assertEquals(account.id.toString(), tokens.decode(refresh, "refresh").getSubject());
    assertThrows(BadJwtException.class, () -> tokens.decode(refresh, "access"));
  }
}
