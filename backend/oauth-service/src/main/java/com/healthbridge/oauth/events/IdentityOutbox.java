package com.healthbridge.oauth.events;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.springframework.amqp.core.*;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
@ConditionalOnProperty(name="healthbridge.oauth.publish-events", havingValue="true")
class IdentityOutbox {
  static final String EXCHANGE = "healthbridge.identity.v1";
  record Pending(String id, String type, String payload, String correlationId, int attempts, String lease) {}
  private final JdbcTemplate db;
  private final TransactionTemplate transactions;
  private final RabbitTemplate rabbit;

  IdentityOutbox(JdbcTemplate db, TransactionTemplate transactions, RabbitTemplate rabbit) {
    this.db = db;
    this.transactions = transactions;
    this.rabbit = rabbit;
  }

  @Scheduled(fixedDelayString="${healthbridge.oauth.outbox-delay:1500}")
  void publish() {
    List<Pending> batch = transactions.execute(status -> {
      String lease = UUID.randomUUID().toString();
      var candidates = db.query("""
          SELECT id,event_type,payload,JSON_UNQUOTE(JSON_EXTRACT(payload,'$.correlationId')),attempts FROM identity_outbox
          WHERE published_at IS NULL AND next_attempt_at<=CURRENT_TIMESTAMP(6)
            AND (lease_until IS NULL OR lease_until < CURRENT_TIMESTAMP(6))
          ORDER BY created_at,id LIMIT 10
          """, (row,index) -> new Pending(row.getString(1), row.getString(2), row.getString(3), row.getString(4), row.getInt(5), lease));
      // Atomic conditional lease works on both MySQL 8.4 and TiDB Cloud Starter (which lacks FOR UPDATE SKIP LOCKED).
      var leased = new java.util.ArrayList<Pending>(candidates.size());
      for (var row : candidates) {
        int claimed = db.update("""
            UPDATE identity_outbox SET lease_id=?, lease_until=DATE_ADD(CURRENT_TIMESTAMP(6), INTERVAL 90 SECOND)
            WHERE id=? AND published_at IS NULL AND next_attempt_at<=CURRENT_TIMESTAMP(6)
              AND (lease_until IS NULL OR lease_until < CURRENT_TIMESTAMP(6))
            """, lease, row.id());
        if (claimed == 1) leased.add(row);
      }
      return leased;
    });
    if (batch == null) return;
    for (var row : batch) {
      boolean success = false;
      try {
        var correlation = new CorrelationData(row.id());
        var message = MessageBuilder.withBody(row.payload().getBytes(StandardCharsets.UTF_8))
            .setMessageId(row.id()).setCorrelationId(row.correlationId()).setContentType(MessageProperties.CONTENT_TYPE_JSON)
            .setDeliveryMode(MessageDeliveryMode.PERSISTENT).build();
        rabbit.send(EXCHANGE, row.type(), message, correlation);
        var result = correlation.getFuture().get(5, TimeUnit.SECONDS);
        success = result.isAck() && correlation.getReturned() == null;
      } catch (InterruptedException interrupted) {
        Thread.currentThread().interrupt();
      } catch (Exception unavailable) {
        // The durable intent remains eligible for a bounded-delay retry.
      }
      if (success) {
        db.update("UPDATE identity_outbox SET published_at=CURRENT_TIMESTAMP(6),lease_id=NULL,lease_until=NULL WHERE id=? AND lease_id=?",row.id(),row.lease());
      } else {
        long seconds = Math.min(300, Duration.ofSeconds(1L << Math.min(row.attempts(),8)).toSeconds());
        db.update("""
            UPDATE identity_outbox SET attempts=attempts+1,next_attempt_at=TIMESTAMPADD(SECOND,?,CURRENT_TIMESTAMP(6)),
              lease_id=NULL,lease_until=NULL WHERE id=? AND lease_id=?
            """,seconds,row.id(),row.lease());
      }
      if (Thread.currentThread().isInterrupted()) return;
    }
  }
}

@Configuration
class IdentityTopology {
  @Bean TopicExchange identityExchange() { return new TopicExchange(IdentityOutbox.EXCHANGE, true, false); }
}
