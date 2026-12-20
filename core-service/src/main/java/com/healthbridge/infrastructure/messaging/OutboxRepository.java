
package com.healthbridge.infrastructure.messaging;

import static com.healthbridge.infrastructure.messaging.DomainEvents.Envelope;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class OutboxRepository {
  record Claimed(Envelope event,String route,int attempts,UUID token) {}
  private static final String FIELDS="""
      id,event_type,schema_version,aggregate_type,aggregate_id,aggregate_version,created_at,correlation_id,causation_id
      """;
  private final JdbcTemplate db;

  OutboxRepository(JdbcTemplate db) { this.db=db; }

  @Transactional
  List<Claimed> claim(int batch,int leaseSeconds,int maximum) {
    db.update("""
        UPDATE outbox_events SET status='FAILED',claim_token=NULL,lease_until=NULL,last_error_code='CLAIM_EXHAUSTED'
        WHERE id IN (SELECT id FROM outbox_events WHERE status='PROCESSING' AND lease_until<=clock_timestamp()
          AND attempt_count>=? LIMIT ? FOR UPDATE SKIP LOCKED)
        """,maximum,batch);
    return db.query("""
        WITH due AS (
          SELECT id FROM outbox_events
          WHERE (status='PENDING' AND next_attempt_at<=clock_timestamp())
             OR (status='PROCESSING' AND lease_until<=clock_timestamp() AND attempt_count<?)
          ORDER BY next_attempt_at,id LIMIT ? FOR UPDATE SKIP LOCKED
        )
        UPDATE outbox_events o SET status='PROCESSING',attempt_count=attempt_count+1,
          claim_token=gen_random_uuid(),lease_until=clock_timestamp()+make_interval(secs=>?)
        WHERE o.id IN (SELECT id FROM due) RETURNING o.*
        """,(r,i) -> new Claimed(envelope(r),r.getString("routing_key"),r.getInt("attempt_count"),
        r.getObject("claim_token",UUID.class)),maximum,batch,leaseSeconds);
  }

  boolean published(Claimed event) {
    return db.update("""
        UPDATE outbox_events SET status='PUBLISHED',published_at=clock_timestamp(),claim_token=NULL,
          lease_until=NULL,last_error_code=NULL WHERE id=? AND claim_token=? AND lease_until>clock_timestamp()
        """,event.event().eventId(),event.token())==1;
  }

  void failed(Claimed event,String reason,int max,int delay) {
    db.update("""
        UPDATE outbox_events SET status=?,last_error_code=?,claim_token=NULL,lease_until=NULL,
          next_attempt_at=clock_timestamp()+make_interval(secs=>?) WHERE id=? AND claim_token=? AND lease_until>clock_timestamp()
        """,event.attempts()>=max ? "FAILED" : "PENDING",reason,delay,event.event().eventId(),event.token());
  }

  public Envelope find(UUID id) {
    return db.query("SELECT "+FIELDS+" FROM outbox_events WHERE id=?",(r,i) -> envelope(r),id).stream().findFirst().orElse(null);
  }

  void prune(int days) {
    db.update("""
        DELETE FROM outbox_events WHERE id IN (
          SELECT o.id FROM outbox_events o WHERE o.status='PUBLISHED'
          AND o.published_at<clock_timestamp()-make_interval(days=>?)
          AND NOT EXISTS(SELECT 1 FROM failed_event_deliveries f WHERE f.event_id=o.id AND f.replayed_at IS NULL)
          AND ((o.routing_key LIKE 'notification.%' AND EXISTS(SELECT 1 FROM processed_events p
               WHERE p.event_id=o.id AND p.consumer_name='notifications'))
            OR (o.routing_key='research.dataset.requested' AND EXISTS(SELECT 1 FROM processed_events p
               WHERE p.event_id=o.id AND p.consumer_name='research'))
            OR (o.routing_key='insurance.preauthorization.requested' AND EXISTS(SELECT 1 FROM processed_events p
               WHERE p.event_id=o.id AND p.consumer_name='insurance'))
            OR (o.routing_key LIKE 'operations.%' AND EXISTS(SELECT 1 FROM processed_events p
               WHERE p.event_id=o.id AND p.consumer_name='audit')))
          ORDER BY o.published_at LIMIT 500 FOR UPDATE SKIP LOCKED)
        """,days);
  }

  private static Envelope envelope(ResultSet r) throws SQLException {
    return new Envelope(r.getObject("id",UUID.class),r.getString("event_type"),r.getInt("schema_version"),
        r.getString("aggregate_type"),r.getObject("aggregate_id",UUID.class),r.getObject("aggregate_version",Long.class),
        r.getObject("created_at",OffsetDateTime.class),r.getObject("correlation_id",UUID.class),
        r.getObject("causation_id",UUID.class),Map.of());
  }
}
