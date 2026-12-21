package com.healthbridge.identity;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.*;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Profile("split-core")
public class IdentityProjection {
  public record Event(int schemaVersion, UUID eventId, String eventType, UUID userId, String email,
                      String role, String accountStatus, long identityVersion, Instant occurredAt,
                      UUID correlationId) {}
  private final JdbcTemplate db;

  public IdentityProjection(JdbcTemplate db) { this.db=db; }

  @Transactional
  public void apply(Event event) {
    if (event.schemaVersion()!=1 || event.eventId()==null || event.userId()==null || event.correlationId()==null
        || event.occurredAt()==null || event.email()==null || event.email().length()>254
        || !event.email().equals(event.email().strip().toLowerCase(Locale.ROOT)) || event.identityVersion()<1
        || !Set.of("PATIENT","DOCTOR","RESEARCHER","ADMIN").contains(event.role())
        || !Set.of("ACTIVE","DISABLED").contains(event.accountStatus())
        || !Set.of("USER_REGISTERED","USER_ROLE_CHANGED","USER_ACCOUNT_ACTIVATED","USER_ACCOUNT_SUSPENDED",
            "USER_ACCOUNT_REACTIVATED","USER_ACCOUNT_UPDATED","USER_ACCOUNT_DEACTIVATED").contains(event.eventType()))
      throw new IllegalArgumentException("Invalid identity event");
    if (Boolean.TRUE.equals(db.queryForObject("SELECT EXISTS(SELECT 1 FROM identity_projection_events WHERE event_id=?)",
        Boolean.class,event.eventId()))) return;
    db.update("""
        INSERT INTO users(id,email,role,status,identity_version,identity_synced_at)
        VALUES (?,?,?,?,?,now())
        ON CONFLICT (id) DO UPDATE SET email=excluded.email,role=excluded.role,status=excluded.status,
          identity_version=excluded.identity_version,identity_synced_at=now(),updated_at=now()
        WHERE users.identity_version < excluded.identity_version
        """,event.userId(),event.email(),event.role(),event.accountStatus(),event.identityVersion());
    db.update("INSERT INTO identity_projection_events(event_id,user_id,identity_version) VALUES (?,?,?) ON CONFLICT DO NOTHING",
        event.eventId(),event.userId(),event.identityVersion());
  }
}

@Component
@Profile("split-core")
class IdentityProjectionConsumer {
  private final ObjectMapper json;
  private final IdentityProjection projection;
  private final io.micrometer.core.instrument.MeterRegistry metrics;

  IdentityProjectionConsumer(ObjectMapper json, IdentityProjection projection,io.micrometer.core.instrument.MeterRegistry metrics) {
    this.json=json; this.projection=projection; this.metrics=metrics;
  }

  @RabbitListener(queues="healthbridge.identity.projection", containerFactory="identityListenerFactory")
  void consume(Message message) {
    try {
      var event=json.readValue(message.getBody(), IdentityProjection.Event.class);
      if (!event.eventId().toString().equals(message.getMessageProperties().getMessageId()))
        throw new IllegalArgumentException("Identity event ID differs from envelope");
      if (message.getMessageProperties().getCorrelationId()!=null && event.correlationId()!=null
          && !event.correlationId().toString().equals(message.getMessageProperties().getCorrelationId()))
        throw new IllegalArgumentException("Identity correlation ID differs from envelope");
      try (var scope=org.slf4j.MDC.putCloseable("correlationId",event.correlationId()==null ? "invalid" : event.correlationId().toString())) {
        projection.apply(event);
        metrics.counter("healthbridge.identity.projection","outcome","processed").increment();
      }
    } catch (java.io.IOException | IllegalArgumentException invalid) {
      metrics.counter("healthbridge.identity.projection","outcome","invalid").increment();
      throw new AmqpRejectAndDontRequeueException("Invalid identity event",invalid);
    } catch (RuntimeException failure) {
      metrics.counter("healthbridge.identity.projection","outcome","failed").increment();
      throw failure;
    }
  }
}

@Configuration
@Profile("split-core")
class IdentityProjectionTopology {
  @Bean Declarables identityProjectionQueues() {
    var exchange=new TopicExchange("healthbridge.identity.v1",true,false);
    var dead=new DirectExchange("healthbridge.identity.dead",true,false);
    var queue=QueueBuilder.durable("healthbridge.identity.projection").deadLetterExchange(dead.getName())
        .deadLetterRoutingKey("projection").build();
    var failed=QueueBuilder.durable("healthbridge.identity.projection.dlq").build();
    return new Declarables(exchange,dead,queue,failed,BindingBuilder.bind(queue).to(exchange).with("#"),
        BindingBuilder.bind(failed).to(dead).with("projection"));
  }

  @Bean SimpleRabbitListenerContainerFactory identityListenerFactory(ConnectionFactory connections) {
    var factory=new SimpleRabbitListenerContainerFactory();
    factory.setConnectionFactory(connections);
    factory.setConcurrentConsumers(1);
    factory.setPrefetchCount(4);
    factory.setDefaultRequeueRejected(false);
    factory.setMissingQueuesFatal(false);
    factory.setAdviceChain(org.springframework.amqp.rabbit.config.RetryInterceptorBuilder.stateless()
        .maxRetries(3).backOffOptions(500,2,4000)
        .recoverer(new org.springframework.amqp.rabbit.retry.RejectAndDontRequeueRecoverer()).build());
    return factory;
  }
}
