package com.healthbridge.appointment;

import com.healthbridge.infrastructure.messaging.DomainEvents;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class InAppNotifications {
  private final JdbcTemplate db;
  private final DomainEvents events;

  public InAppNotifications(JdbcTemplate db,DomainEvents events) { this.db=db; this.events=events; }

  @Transactional
  public void add(UUID recipient,String type,String title,String message,UUID resource,OffsetDateTime now) {
    if (events.enabled()) {
      UUID event=events.enqueue(type,"notification",resource,null,"notification."+type.toLowerCase(java.util.Locale.ROOT),0);
      db.update("""
          INSERT INTO notification_intents(event_id,recipient_id,notification_type,title,message,resource_id,created_at)
          VALUES (?,?,?,?,?,?,?)
          """,event,recipient,type,title,message,resource,now);
      return;
    }
    db.update("""
        INSERT INTO notifications(recipient_id,type,title,message,resource_id,created_at) VALUES (?,?,?,?,?,?)
        """,recipient,type,title,message,resource,now);
  }
}
