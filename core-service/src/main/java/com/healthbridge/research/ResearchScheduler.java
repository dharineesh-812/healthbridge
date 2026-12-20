
package com.healthbridge.research;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

@Configuration(value = "researchSchedulingConfiguration", proxyBeanMethods = false)
class ResearchScheduler {
  @Bean(defaultCandidate = false)
  ThreadPoolTaskScheduler researchScheduler() {
    var scheduler = new ThreadPoolTaskScheduler();
    scheduler.setPoolSize(1);
    scheduler.setThreadNamePrefix("healthbridge-research-");
    return scheduler;
  }
}
