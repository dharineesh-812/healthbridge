
package com.healthbridge.infrastructure.messaging;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class BrokerPublisher {
  static class PublicationFailure extends RuntimeException {
    final String code;
    PublicationFailure(String code) { super(code); this.code=code; }
  }
  private final ObjectMapper json;
  private final RabbitTemplate rabbit;
  private final int timeoutMillis;

  BrokerPublisher(ObjectMapper json,RabbitTemplate rabbit,@Value("${healthbridge.messaging.confirm-timeout-ms:2500}") int timeoutMillis) {
    this.json=json;
    this.rabbit=rabbit;
    this.timeoutMillis=Math.max(100,Math.min(10000,timeoutMillis));
  }

  void publish(String exchange,String route,DomainEvents.Envelope event,int attempt) {
    final byte[] body;
    try { body=json.writeValueAsBytes(event); }
    catch (JsonProcessingException invalid) { throw new PublicationFailure("INVALID_EVENT"); }
    var data=new CorrelationData(UUID.randomUUID().toString());
    var message=MessageBuilder.withBody(body).setContentType("application/json")
        .setDeliveryMode(MessageDeliveryMode.PERSISTENT).setMessageId(event.eventId().toString())
        .setCorrelationId(event.correlationId().toString()).setHeader("hb-attempt",attempt).build();
    try {
      rabbit.send(exchange,route,message,data);
      var result=data.getFuture().get(timeoutMillis,TimeUnit.MILLISECONDS);
      if (data.getReturned()!=null) throw new PublicationFailure("UNROUTABLE");
      if (!result.isAck()) throw new PublicationFailure("BROKER_NACK");
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      throw new PublicationFailure("INTERRUPTED");
    } catch (java.util.concurrent.TimeoutException timedOut) {
      throw new PublicationFailure("CONFIRM_TIMEOUT");
    } catch (org.springframework.amqp.AmqpException | java.util.concurrent.ExecutionException unavailable) {
      throw new PublicationFailure("BROKER_UNAVAILABLE");
    }
  }
}
