package com.healthbridge.oauth.identity;

import io.micrometer.core.instrument.MeterRegistry;
import java.security.Principal;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
class IdentityOperationsApi {
  private final IdentityService identities;
  private final JdbcTemplate db;
  private final MeterRegistry metrics;

  IdentityOperationsApi(IdentityService identities, JdbcTemplate db, MeterRegistry metrics) {
    this.identities=identities;
    this.db=db;
    this.metrics=metrics;
  }

  @GetMapping("/api/v1/auth/admin/operations")
  Map<String,Object> operations(Principal principal) {
    var actor=identities.identity(principal.getName());
    if (!"ADMIN".equals(actor.role()) || !"ACTIVE".equals(actor.status()))
      throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    long pending=db.queryForObject("SELECT count(*) FROM identity_outbox WHERE published_at IS NULL",Long.class);
    long published=db.queryForObject("SELECT count(*) FROM identity_outbox WHERE published_at IS NOT NULL",Long.class);
    var login=metrics.find("healthbridge.identity.requests").tag("endpoint","login").timer();
    var token=metrics.find("healthbridge.identity.requests").tag("endpoint","token").timer();
    return Map.of("oauth","UP","mysql","UP","pending",pending,"published",published,
        "loginFailures",failures("login"),"tokenFailures",failures("token"),
        "loginMeanMs",login==null ? 0 : login.mean(java.util.concurrent.TimeUnit.MILLISECONDS),
        "tokenMeanMs",token==null ? 0 : token.mean(java.util.concurrent.TimeUnit.MILLISECONDS));
  }

  private double failures(String endpoint) {
    return metrics.find("healthbridge.identity.failures").tag("endpoint",endpoint).counters().stream()
        .mapToDouble(io.micrometer.core.instrument.Counter::count).sum();
  }
}
