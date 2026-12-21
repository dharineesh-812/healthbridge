
package com.healthbridge.infrastructure.cache;

import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
public class EndpointRateLimiter {
  private record Rule(String name,String method,Pattern path,int limit,boolean lowRisk) {
    Rule(String name,String method,String path,int limit,boolean lowRisk) {
      this(name,method,Pattern.compile("/api/v1/"+path),limit,lowRisk);
    }
  }
  private static final List<Rule> RULES=List.of(
      new Rule("login","POST","auth/login",50,false),
      new Rule("registration","POST","auth/register/[^/]+",30,false),
      new Rule("doctor-search","GET","doctors",240,true),
      new Rule("matching","POST","discovery/match",60,false),
      new Rule("insurance","POST","insurance/eligibility/check",60,false),
      new Rule("document-upload","POST","medical-records/[^/]+/documents",30,false),
      new Rule("dataset-generation","POST","research/projects/[^/]+/datasets/generate",20,false),
      new Rule("dataset-export","POST","research/datasets/[^/]+/exports",30,false),
      new Rule("dataset-download","GET","research/exports/[^/]+/download",40,false));
  private static final DefaultRedisScript<Long> WINDOW = new DefaultRedisScript<>("""
      local current=redis.call('INCR',KEYS[1])
      if current==1 then redis.call('EXPIRE',KEYS[1],ARGV[1]) end
      return current
      """,Long.class);
  private final StringRedisTemplate redis;
  private final JdbcTemplate db;
  private final RedisAvailability circuit;
  private final MeterRegistry metrics;
  private final Environment env;
  private final boolean enabled;

  EndpointRateLimiter(StringRedisTemplate redis,JdbcTemplate db,RedisAvailability circuit,MeterRegistry metrics,
      Environment env,@Value("${healthbridge.rate-limit.enabled:false}") boolean enabled) {
    this.redis=redis;
    this.db=db;
    this.circuit=circuit;
    this.metrics=metrics;
    this.env=env;
    this.enabled=enabled;
  }

  public OncePerRequestFilter filter() {
    return new OncePerRequestFilter() {
      @Override protected void doFilterInternal(HttpServletRequest request,HttpServletResponse response,FilterChain chain)
          throws ServletException,IOException {
        Rule rule=enabled ? RULES.stream().filter(r -> r.method().equals(request.getMethod())
            && r.path().matcher(request.getServletPath()).matches()).findFirst().orElse(null) : null;
        if (rule!=null && !allow(rule,request,response)) return;
        chain.doFilter(request,response);
      }
    };
  }

  private boolean allow(Rule rule,HttpServletRequest request,HttpServletResponse response) throws IOException {
    int cap=Math.max(1,env.getProperty("healthbridge.rate-limit."+rule.name(),Integer.class,rule.limit()));
    long seconds=Instant.now().getEpochSecond();
    long period=seconds/60*60;
    var principal=SecurityContextHolder.getContext().getAuthentication();
    String actor=principal!=null && principal.isAuthenticated()
        && !(principal instanceof org.springframework.security.authentication.AnonymousAuthenticationToken)
        ? "user:"+principal.getName() : "ip:"+request.getRemoteAddr();
    String hash=ReferenceCache.digest(rule.name()+":"+actor);
    Long count=null;
    if (circuit.permitted()) {
      try { count=redis.execute(WINDOW,List.of("hb:limits:v1:"+hash+":"+period),"65"); }
      catch (DataAccessException unavailable) { circuit.unavailable(); }
    }
    if (count==null) {
      metrics.counter("healthbridge.rate.fallback","endpoint",rule.name()).increment();
      if (rule.lowRisk()) return true;
      cap=Math.max(1,cap/2);
      try {
        count=db.queryForObject("""
            INSERT INTO rate_limit_fallback(key_hash,window_start,request_count,expires_at)
            VALUES (?,?,1,to_timestamp(?)) ON CONFLICT (key_hash,window_start)
            DO UPDATE SET request_count=rate_limit_fallback.request_count+1 RETURNING request_count
            """,Long.class,hash,period,period+120);
      } catch (DataAccessException unavailable) {
        problem(response,503,15,"Request protection is temporarily unavailable.");
        return false;
      }
    }
    if (count<=cap) return true;
    metrics.counter("healthbridge.rate.rejected","endpoint",rule.name()).increment();
    problem(response,429,period+60-seconds,"Please retry after the rate limit resets.");
    return false;
  }

  private void problem(HttpServletResponse response,int status,long retry,String detail) throws IOException {
    response.setStatus(status);
    response.setHeader("Retry-After",Long.toString(retry));
    response.setContentType("application/problem+json");
    response.getWriter().write("{\"status\":"+status+",\"detail\":\""+detail+"\"}");
  }
}
