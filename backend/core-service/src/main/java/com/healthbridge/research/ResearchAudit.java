
package com.healthbridge.research;

import java.util.UUID;
import com.healthbridge.infrastructure.messaging.DomainEvents;
import org.slf4j.MDC;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
class ResearchAudit {
  private final JdbcTemplate db;
  private final DomainEvents events;

  ResearchAudit(JdbcTemplate db,DomainEvents events) { this.db = db; this.events = events; }

  void record(UUID actor, UUID project, UUID resource, String event) {
    append(actor, project, resource, event, "SUCCESS");
    if (events.enabled() && project!=null && ("CONSENT_WITHDRAWN".equals(event) || "CONSENT_GRANTED".equals(event))) {
      events.enqueue(event,"operation",project,null,"operations.research."+event.toLowerCase(java.util.Locale.ROOT),0);
    }
  }

  @Transactional(propagation = Propagation.REQUIRES_NEW)
  void denied(UUID actor, UUID project, UUID resource, String event) {
    append(actor, project, resource, event, "DENIED");
  }

  void append(UUID actor, UUID project, UUID resource, String event, String outcome) {
    String correlation = MDC.get("researchCorrelation");
    db.update("""
        INSERT INTO research_audit(actor_id,project_id,resource_id,event,outcome,correlation_id) VALUES (?,?,?,?,?,?)
        """, actor, project, resource, event, outcome, correlation == null ? UUID.randomUUID() : UUID.fromString(correlation));
  }
}
