
package com.healthbridge.infrastructure.messaging;

import java.time.Duration;
import org.springframework.jdbc.core.JdbcTemplate;
import java.time.OffsetDateTime;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.stereotype.Component;

@Configuration(proxyBeanMethods=false)
@EnableScheduling
@ConditionalOnProperty(name="healthbridge.messaging.enabled",havingValue="true")
class MessagingSchedulerConfiguration {
  @Bean(defaultCandidate=false) ThreadPoolTaskScheduler outboxScheduler() {
    var scheduler=new ThreadPoolTaskScheduler();
    scheduler.setPoolSize(1);
    scheduler.setThreadNamePrefix("healthbridge-outbox-");
    return scheduler;
  }
}

@Component
@ConditionalOnProperty(name="healthbridge.messaging.enabled",havingValue="true")
class OutboxPublisher {
  private final OutboxRepository outbox;
  private final BrokerPublisher broker;
  private final MeterRegistry metrics;
  private final int batch;
  private final int maxAttempts;
  private final int leaseSeconds;
  private final int retryBaseSeconds;
  private final int retentionDays;
  private final JdbcTemplate db;

  OutboxPublisher(OutboxRepository outbox,BrokerPublisher broker,MeterRegistry metrics,JdbcTemplate db,
      @Value("${healthbridge.messaging.batch:8}") int batch,
      @Value("${healthbridge.messaging.max-publish-attempts:15}") int maxAttempts,
      @Value("${healthbridge.messaging.lease-seconds:180}") int leaseSeconds,
      @Value("${healthbridge.messaging.publish-backoff-seconds:2}") int retryBaseSeconds,
      @Value("${healthbridge.messaging.retention-days:30}") int retentionDays) {
    this.outbox=outbox;
    this.broker=broker;
    this.metrics=metrics;
    this.batch=Math.max(1,Math.min(batch,12));
    this.maxAttempts=Math.max(1,maxAttempts);
    this.leaseSeconds=Math.max(180,leaseSeconds);
    this.retryBaseSeconds=Math.max(1,Math.min(retryBaseSeconds,60));
    this.retentionDays=Math.max(8,retentionDays);
    this.db=db;
  }

  @Scheduled(fixedDelayString="${healthbridge.messaging.poll-ms:500}",scheduler="outboxScheduler")
  void run() {
    for (var claim : outbox.claim(batch,leaseSeconds,maxAttempts)) {
      var event=claim.event();
      try (var request=MDC.putCloseable("correlationId",event.correlationId().toString());
           var message=MDC.putCloseable("eventId",event.eventId().toString())) {
        try {
          broker.publish(BrokerTopology.EVENTS,claim.route(),event,0);
          if (outbox.published(claim)) {
            metrics.counter("healthbridge.outbox.publish","outcome","published").increment();
            metrics.timer("healthbridge.outbox.latency").record(Duration.between(event.occurredAt(),OffsetDateTime.now()));
          }
        } catch (BrokerPublisher.PublicationFailure failure) {
          int delay=Math.min(180,retryBaseSeconds*(1 << Math.min(claim.attempts()-1,7)));
          outbox.failed(claim,failure.code,maxAttempts,delay);
          metrics.counter("healthbridge.outbox.publish","outcome","retry").increment();
          if (claim.attempts()>=maxAttempts)
            LoggerFactory.getLogger(getClass()).warn("Outbox publication exhausted: {}",failure.code);
        }
      }
    }
  }

  @Scheduled(fixedDelay=60000,scheduler="outboxScheduler")
  void cleanup() {
    outbox.prune(retentionDays);
    db.update("""
        DELETE FROM rate_limit_fallback WHERE (key_hash,window_start) IN (
          SELECT key_hash,window_start FROM rate_limit_fallback WHERE expires_at<=now()
          ORDER BY expires_at LIMIT 500 FOR UPDATE SKIP LOCKED)
        """);
  }
}
