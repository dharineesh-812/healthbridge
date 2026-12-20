
package com.healthbridge.infrastructure;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class ScheduledLeases {
  private final JdbcTemplate db;
  ScheduledLeases(JdbcTemplate db) { this.db=db; }

  public void run(String name,int seconds,Runnable task) {
    UUID token=UUID.randomUUID();
    int claimed=db.update("""
        INSERT INTO scheduled_job_leases(name,token,expires_at)
        VALUES (?,?,clock_timestamp()+make_interval(secs=>?))
        ON CONFLICT(name) DO UPDATE SET token=excluded.token,expires_at=excluded.expires_at
        WHERE scheduled_job_leases.expires_at<=clock_timestamp()
        """,name,token,seconds);
    if (claimed==0) return;
    try { task.run(); }
    finally { db.update("DELETE FROM scheduled_job_leases WHERE name=? AND token=?",name,token); }
  }
}
