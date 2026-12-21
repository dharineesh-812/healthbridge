package com.healthbridge.identity;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.*;

@Configuration
@Profile("!split-core")
class AdminProvisioning {
  @Bean
  ApplicationRunner provision(
      IdentityService service,
      Accounts accounts,
      @Value("${HEALTHBRIDGE_ADMIN_EMAIL:}") String email,
      @Value("${HEALTHBRIDGE_ADMIN_PASSWORD:}") String password) {
    return args -> {
      if (email.isBlank() && password.isBlank()) return;
      if (!email.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+") || password.isBlank())
        throw new IllegalArgumentException("Invalid administrator provisioning settings");
      var existing = accounts.findByEmail(email.trim().toLowerCase(java.util.Locale.ROOT));
      if (existing.isEmpty()) service.create(email, password, "ADMIN");
      else if (!existing.get().role.equals("ADMIN"))
        throw new IllegalStateException("Provisioning address is already registered");
    };
  }
}
