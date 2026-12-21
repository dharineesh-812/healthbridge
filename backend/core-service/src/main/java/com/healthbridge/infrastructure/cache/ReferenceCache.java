
package com.healthbridge.infrastructure.cache;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.IntStream;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class ReferenceCache {
  public enum Region {
    DOCTOR("directory",600), DOCTOR_SEARCH("directory",120), HOSPITAL("directory",900),
    HOSPITAL_SEARCH("directory",300), SPECIALTIES("directory",3600),
    INSURERS("insurance",900), PLANS("insurance",900), RECORD_CATEGORIES("medical",1800);

    final String namespace;
    final int seconds;
    Region(String namespace,int seconds) { this.namespace=namespace; this.seconds=seconds; }
    String tag() { return name().toLowerCase(java.util.Locale.ROOT).replace('_','-'); }
  }
  private final StringRedisTemplate redis;
  private final JdbcTemplate db;
  private final ObjectMapper json;
  private final MeterRegistry metrics;
  private final RedisAvailability circuit;
  private final Environment env;
  private final boolean enabled;
  private final ReentrantLock[] locks = IntStream.range(0,128).mapToObj(i -> new ReentrantLock()).toArray(ReentrantLock[]::new);

  public ReferenceCache(StringRedisTemplate redis,JdbcTemplate db,ObjectMapper json,MeterRegistry metrics,
      RedisAvailability circuit,Environment env,@Value("${healthbridge.cache.enabled:false}") boolean enabled) {
    this.redis=redis;
    this.db=db;
    this.json=json;
    this.metrics=metrics;
    this.circuit=circuit;
    this.env=env;
    this.enabled=enabled;
  }

  public <T> T get(Region region, Object parameters, TypeReference<T> type, Supplier<T> loader) {
    if (!enabled || !circuit.permitted()) {
      mark(region,"bypass");
      return loader.get();
    }
    // The generation shares the write transaction of the authoritative catalog.
    Long generation = db.queryForObject("SELECT generation FROM cache_generations WHERE namespace=?",Long.class,region.namespace);
    String key;
    try { key="hb:cache:v1:"+region.tag()+":"+generation+":"+digest(json.writeValueAsString(parameters)); }
    catch (com.fasterxml.jackson.core.JsonProcessingException failure) { return loader.get(); }
    T found = read(key,type,region);
    if (found!=null) { mark(region,"hit"); return found; }
    if (!circuit.permitted()) return loader.get();
    ReentrantLock lock=locks[Math.floorMod(key.hashCode(),locks.length)];
    boolean acquired;
    try { acquired=lock.tryLock(250,TimeUnit.MILLISECONDS); }
    catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); return loader.get(); }
    try {
      if (acquired) {
        found=read(key,type,region);
        if (found!=null) { mark(region,"hit"); return found; }
      }
      mark(region,"miss");
      T fresh=loader.get();
      if (acquired && circuit.permitted() && fresh!=null) write(key,fresh,region);
      return fresh;
    } finally { if (acquired) lock.unlock(); }
  }

  private <T> T read(String key,TypeReference<T> type,Region region) {
    try {
      String stored=redis.opsForValue().get(key);
      return stored==null ? null : json.readValue(stored,type);
    } catch (org.springframework.dao.DataAccessException unavailable) {
      circuit.unavailable(); mark(region,"failure"); return null;
    } catch (com.fasterxml.jackson.core.JsonProcessingException invalid) {
      mark(region,"invalid"); return null;
    }
  }

  private void write(String key,Object value,Region region) {
    int ttl=Math.max(1,env.getProperty("healthbridge.cache.ttl."+region.tag(),Integer.class,region.seconds));
    try {
      String data=json.writeValueAsString(value);
      if (data.length()<=262144)
        redis.opsForValue().set(key,data,Duration.ofSeconds(ttl+ThreadLocalRandom.current().nextInt(ttl/10+1)));
    } catch (org.springframework.dao.DataAccessException unavailable) {
      circuit.unavailable(); mark(region,"failure");
    } catch (com.fasterxml.jackson.core.JsonProcessingException invalid) { mark(region,"invalid"); }
  }

  private void mark(Region region,String outcome) {
    metrics.counter("healthbridge.cache.requests","region",region.tag(),"outcome",outcome).increment();
  }

  public static String digest(String value) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
  }
}
