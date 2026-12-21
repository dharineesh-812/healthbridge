package com.healthbridge.oauth.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
class IdentityRateLimits {
  private final JdbcTemplate db;
  private final TransactionTemplate transactions;
  private final MeterRegistry metrics;

  IdentityRateLimits(JdbcTemplate db, TransactionTemplate transactions, MeterRegistry metrics) {
    this.db=db;
    this.transactions=transactions;
    this.metrics=metrics;
  }

  OncePerRequestFilter filter() {
    return new OncePerRequestFilter() {
      @Override protected void doFilterInternal(HttpServletRequest request,HttpServletResponse response,FilterChain chain)
          throws ServletException,IOException {
        String path=request.getServletPath();
        if (!"POST".equals(request.getMethod())) { chain.doFilter(request,response); return; }
        String rule;
        int limit;
        if (path.equals("/oauth/sign-in")) { rule="login"; limit=50; }
        else if (path.startsWith("/api/v1/auth/register/")) { rule="register"; limit=30; }
        else if (path.equals("/api/v1/auth/password")) { rule="password"; limit=10; }
        else if (path.equals("/oauth2/token")) { rule="token"; limit=300; }
        else { chain.doFilter(request,response); return; }
        long now=Instant.now().getEpochSecond(), window=now/60*60;
        String key=hash(rule+":"+request.getRemoteAddr());
        try {
          Integer count=transactions.execute(status -> {
            db.update("""
                INSERT INTO identity_rate_limits(key_hash,window_start,request_count) VALUES(?,?,1)
                ON DUPLICATE KEY UPDATE request_count=request_count+1
                """, key,window);
            return db.queryForObject("SELECT request_count FROM identity_rate_limits WHERE key_hash=? AND window_start=?",Integer.class,key,window);
          });
          if (count==null || count>limit) { reject(response,429,window+60-now); return; }
        } catch (DataAccessException unavailable) { reject(response,503,15); return; }
        var sample=io.micrometer.core.instrument.Timer.start(metrics);
        try { chain.doFilter(request,response); }
        finally {
          sample.stop(metrics.timer("healthbridge.identity.requests","endpoint",rule));
          String redirect=response.getHeader("Location");
          if (response.getStatus()>=400 || ("login".equals(rule) && redirect!=null && redirect.contains("?error")))
            metrics.counter("healthbridge.identity.failures","endpoint",rule).increment();
        }
      }
    };
  }

  @Scheduled(fixedDelay=60000)
  void expire() { db.update("DELETE FROM identity_rate_limits WHERE window_start<?",Instant.now().getEpochSecond()-120); }

  private String hash(String value) {
    try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); }
    catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
  }

  private void reject(HttpServletResponse response,int status,long retry) throws IOException {
    response.setStatus(status);
    response.setHeader("Retry-After",Long.toString(retry));
    response.setContentType("application/problem+json");
    response.getWriter().write("{\"status\":"+status+",\"detail\":\"Request protection limit reached or temporarily unavailable.\"}");
  }
}
