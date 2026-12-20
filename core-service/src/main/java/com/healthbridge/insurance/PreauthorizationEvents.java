
package com.healthbridge.insurance;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class PreauthorizationEvents {
  private final JdbcTemplate db;
  PreauthorizationEvents(JdbcTemplate db) { this.db=db; }

  public void resolve(UUID id) {
    db.update("""
        UPDATE insurance_preauthorization_requests SET request_status=CASE
          WHEN expires_at<=clock_timestamp() THEN 'EXPIRED' ELSE simulated_outcome END,resolved_at=clock_timestamp()
        WHERE id=? AND request_status='REQUESTED'
        """,id);
  }
}
