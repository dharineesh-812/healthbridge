package com.healthbridge.oauth;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class OAuthApplication {
  public static void main(String[] args) {
    SpringApplication.run(OAuthApplication.class, args);
  }
}
