
package com.healthbridge.infrastructure.messaging;

import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DomainEvents {
  public record Envelope(UUID eventId,String eventType,int schemaVersion,String aggregateType,UUID aggregateId,
      Long aggregateVersion,OffsetDateTime occurredAt,UUID correlationId,UUID causationId,Map<String,String> payload) {}
  private final JdbcTemplate db;
  private final boolean enabled;

  DomainEvents(JdbcTemplate db,@Value("${healthbridge.messaging.enabled:false}") boolean enabled) {
    this.db=db;
    this.enabled=enabled;
  }

  public boolean enabled() { return enabled; }

  @Transactional(propagation=Propagation.MANDATORY)
  public UUID enqueue(String type,String aggregate,UUID id,Long version,String route,int delaySeconds) {
    if (!enabled) return null;
    String correlation=MDC.get("correlationId");
    String origin=MDC.get("eventId");
    UUID event=UUID.randomUUID();
    db.update("""
        INSERT INTO outbox_events(id,event_type,schema_version,aggregate_type,aggregate_id,aggregate_version,
           routing_key,correlation_id,causation_id,next_attempt_at)
        VALUES (?,?,1,?,?,?,?,?,?,clock_timestamp()+make_interval(secs=>?))
        """, event,type,aggregate,id,version,route,correlation==null ? UUID.randomUUID() : UUID.fromString(correlation),
        origin==null ? null : UUID.fromString(origin),delaySeconds);
    return event;
  }
}
