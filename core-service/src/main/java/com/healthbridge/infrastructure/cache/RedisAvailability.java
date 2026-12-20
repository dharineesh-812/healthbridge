
package com.healthbridge.infrastructure.cache;

import java.util.concurrent.atomic.AtomicLong;
import org.springframework.stereotype.Component;

@Component
public class RedisAvailability {
  private final AtomicLong retryAt = new AtomicLong();
  public boolean permitted() { long retry=retryAt.get(); return retry==0 || System.nanoTime()-retry>=0; }
  public void unavailable() { retryAt.set(System.nanoTime() + 2_000_000_000L); }
}
