
package com.healthbridge.infrastructure.messaging;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.healthbridge.research.DatasetEvents;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.io.IOException;
import java.util.UUID;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name="healthbridge.messaging.enabled",havingValue="true")
class BrokerConsumers {
  private final ObjectMapper json;
  private final OutboxRepository outbox;
  private final EventEffects effects;
  private final DatasetEvents datasets;
  private final BrokerPublisher broker;
  private final MeterRegistry metrics;

  BrokerConsumers(ObjectMapper json,OutboxRepository outbox,EventEffects effects,DatasetEvents datasets,
      BrokerPublisher broker,MeterRegistry metrics) {
    this.json=json;
    this.outbox=outbox;
    this.effects=effects;
    this.datasets=datasets;
    this.broker=broker;
    this.metrics=metrics;
  }

  @RabbitListener(queues="healthbridge.notifications",concurrency="2")
  void notification(Message message) { consume(message,"notifications"); }

  @RabbitListener(queues="healthbridge.insurance",concurrency="1")
  void insurance(Message message) { consume(message,"insurance"); }

  @RabbitListener(queues="healthbridge.research",concurrency="1")
  void research(Message message) { consume(message,"research"); }

  @RabbitListener(queues="healthbridge.audit",concurrency="1")
  void operations(Message message) { consume(message,"audit"); }

  private void consume(Message message,String consumer) {
    int attempt=attempt(message);
    DomainEvents.Envelope event=decode(message);
    Timer.Sample timer=Timer.start(metrics);
    try (var correlation=MDC.putCloseable("correlationId",event.correlationId().toString());
         var identifier=MDC.putCloseable("eventId",event.eventId().toString())) {
      try {
        var expected=outbox.find(event.eventId());
        if (!event.equals(expected) || !supported(consumer,event))
          throw new IllegalArgumentException("Event does not match its durable definition");
        boolean applied;
        if ("research".equals(consumer)) {
          if (effects.processed(event.eventId(),consumer)) applied=false;
          else {
            applied=datasets.run(event.aggregateId()) && effects.mark(event.eventId(),consumer);
          }
        } else applied=effects.processDatabase(event,consumer);
        mark(consumer,applied ? "processed" : "duplicate");
      } catch (IllegalArgumentException invalid) {
        reject(event.eventId(),consumer,attempt+1,"INVALID_EVENT");
      } catch (RuntimeException temporary) {
        if (attempt>=3) reject(event.eventId(),consumer,attempt+1,"RETRY_EXHAUSTED");
        else retry(event,consumer,attempt+1);
      }
    } finally {
      timer.stop(metrics.timer("healthbridge.events.processing","consumer",consumer));
    }
  }

  private boolean supported(String consumer,DomainEvents.Envelope event) {
    return switch (consumer) {
      case "notifications" -> "notification".equals(event.aggregateType());
      case "research" -> "ResearchDatasetGenerationRequested".equals(event.eventType());
      case "insurance" -> "InsurancePreauthorizationRequested".equals(event.eventType());
      case "audit" -> "operation".equals(event.aggregateType());
      default -> false;
    };
  }

  private void retry(DomainEvents.Envelope event,String consumer,int next) {
    try {
      broker.publish(BrokerTopology.RETRIES,consumer+"."+next,event,next);
      mark(consumer,"retry");
    } catch (BrokerPublisher.PublicationFailure unavailable) {
      mark(consumer,"broker-unavailable");
      reject(event.eventId(),consumer,next,"RETRY_PUBLISH_FAILED");
    }
  }

  private void reject(UUID id,String consumer,int attempts,String code) {
    try { effects.failed(id,consumer,attempts,code); }
    catch (DataAccessException unavailable) {
      LoggerFactory.getLogger(getClass()).warn("Failure metadata deferred to broker dead-letter queue");
    }
    mark(consumer,"dead-letter");
    throw new AmqpRejectAndDontRequeueException(code);
  }

  private void mark(String consumer,String result) {
    metrics.counter("healthbridge.events.consumer","consumer",consumer,"outcome",result).increment();
  }

  private static int attempt(Message message) {
    Object value=message.getMessageProperties().getHeaders().get("hb-attempt");
    return value instanceof Number n ? Math.max(0,Math.min(n.intValue(),3)) : 0;
  }

  private DomainEvents.Envelope decode(Message message) {
    if (message.getBody().length>8192) throw new AmqpRejectAndDontRequeueException("EVENT_TOO_LARGE");
    try {
      var event=json.readValue(message.getBody(),DomainEvents.Envelope.class);
      if (event==null || event.eventId()==null || event.correlationId()==null || event.aggregateId()==null
          || event.schemaVersion()!=1 || event.payload()==null || !event.payload().isEmpty())
        throw new AmqpRejectAndDontRequeueException("INVALID_EVENT");
      return event;
    } catch (IOException failure) { throw new AmqpRejectAndDontRequeueException("MALFORMED_EVENT"); }
  }
}
