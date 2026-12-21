
package com.healthbridge.infrastructure.messaging;

import com.healthbridge.insurance.PreauthorizationEvents;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class EventEffects {
  private final JdbcTemplate db;
  private final PreauthorizationEvents authorization;

  EventEffects(JdbcTemplate db,PreauthorizationEvents authorization) {
    this.db=db;
    this.authorization=authorization;
  }

  @Transactional
  boolean processDatabase(DomainEvents.Envelope event,String consumer) {
    if (!mark(event.eventId(),consumer)) return false;
    if ("notifications".equals(consumer)) {
      db.update("""
          INSERT INTO notifications(recipient_id,type,title,message,resource_id,created_at)
          SELECT i.recipient_id,i.notification_type,i.title,i.message,i.resource_id,i.created_at
          FROM notification_intents i JOIN users u ON u.id=i.recipient_id AND u.status='ACTIVE'
          WHERE i.event_id=?
            AND (i.notification_type<>'WAITLIST_OFFER' OR EXISTS (
              SELECT 1 FROM waitlist_entries w WHERE w.id=i.resource_id AND w.status='OFFERED'
                AND w.offer_expires_at>clock_timestamp()))
          """,event.eventId());
    } else if ("insurance".equals(consumer)) authorization.resolve(event.aggregateId());
    return true;
  }

  boolean processed(UUID event,String consumer) {
    return Boolean.TRUE.equals(db.queryForObject("""
        SELECT EXISTS(SELECT 1 FROM processed_events WHERE event_id=? AND consumer_name=?)
        """,Boolean.class,event,consumer));
  }

  boolean mark(UUID event,String consumer) {
    return db.update("""
        INSERT INTO processed_events(event_id,consumer_name) VALUES (?,?) ON CONFLICT DO NOTHING
        """,event,consumer)==1;
  }

  void failed(UUID event,String consumer,int attempts,String code) {
    db.update("""
        INSERT INTO failed_event_deliveries(event_id,consumer_name,attempts,failure_code)
        SELECT id,?,?,? FROM outbox_events WHERE id=?
        ON CONFLICT(event_id,consumer_name) DO UPDATE SET attempts=excluded.attempts,failure_code=excluded.failure_code,
          failed_at=clock_timestamp(),replayed_at=NULL
        """,consumer,attempts,code,event);
  }
}
