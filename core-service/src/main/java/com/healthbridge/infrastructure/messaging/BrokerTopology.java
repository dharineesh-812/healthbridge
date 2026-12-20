
package com.healthbridge.infrastructure.messaging;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.amqp.core.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

@Configuration(proxyBeanMethods=false)
@ConditionalOnProperty(name="healthbridge.messaging.enabled",havingValue="true")
class BrokerTopology {
  static final String EVENTS="healthbridge.events";
  static final String RETRIES="healthbridge.retry";
  static final String DEAD="healthbridge.dead";
  static final List<String> CONSUMERS=List.of("notifications","research","insurance","audit");
  static final String PREFIX="healthbridge.";

  @Bean Declarables healthBridgeMessaging(Environment env) {
    List<Declarable> declarations=new ArrayList<>();
    declarations.add(new TopicExchange(EVENTS,true,false));
    declarations.add(new DirectExchange(RETRIES,true,false));
    declarations.add(new DirectExchange(DEAD,true,false));
    Map<String,String> routes=Map.of("notifications","notification.#","research","research.dataset.requested",
        "insurance","insurance.preauthorization.requested","audit","operations.#");
    for (String consumer : CONSUMERS) {
      String queue=PREFIX+consumer;
      declarations.add(QueueBuilder.durable(queue).deadLetterExchange(DEAD).deadLetterRoutingKey(consumer).build());
      declarations.add(new Binding(queue,Binding.DestinationType.QUEUE,EVENTS,routes.get(consumer),null));
      declarations.add(QueueBuilder.durable(queue+".dlq").ttl(604_800_000).maxLength(10_000).build());
      declarations.add(new Binding(queue+".dlq",Binding.DestinationType.QUEUE,DEAD,consumer,null));
      for (int attempt=1;attempt<=3;attempt++) {
        int[] defaults={5000,30000,120000};
        int delay=Math.max(100,env.getProperty("healthbridge.messaging.retry-"+attempt+"-ms",Integer.class,defaults[attempt-1]));
        String route=consumer+"."+attempt;
        String retry=queue+".retry."+attempt;
        declarations.add(QueueBuilder.durable(retry).ttl(delay).deadLetterExchange("").deadLetterRoutingKey(queue).build());
        declarations.add(new Binding(retry,Binding.DestinationType.QUEUE,RETRIES,route,null));
      }
    }
    return new Declarables(declarations);
  }
}
