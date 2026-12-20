
package com.healthbridge.infrastructure.messaging;

import com.healthbridge.storage.ObjectStorageService;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Meter;
import java.security.Principal;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.slf4j.MDC;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/admin/system")
class SystemOperations {
  record Row(UUID id,String type,String aggregate,String state,int attempts,OffsetDateTime createdAt,
      OffsetDateTime nextAttemptAt,String error) {}
  record Failure(UUID id,String type,String source,int attempts,OffsetDateTime failedAt,String reason,boolean replayable) {}
  record Page<T>(List<T> items,int page,boolean hasNext) {}
  record Metric(String name,Map<String,String> tags,Map<String,Double> values) {}
  private final JdbcTemplate db;
  private final ObjectStorageService storage;
  private final RedisConnectionFactory redis;
  private final RabbitAdmin rabbit;
  private final MeterRegistry metrics;
  private final DomainEvents events;
  private final boolean splitIdentity;

  SystemOperations(JdbcTemplate db,ObjectStorageService storage,RedisConnectionFactory redis,ConnectionFactory rabbit,
      MeterRegistry metrics,DomainEvents events,org.springframework.core.env.Environment environment) {
    this.db=db;
    this.storage=storage;
    this.redis=redis;
    this.rabbit=new RabbitAdmin(rabbit);
    this.metrics=metrics;
    this.events=events;
    this.splitIdentity=environment.matchesProfiles("split-core");
  }

  @GetMapping("/health")
  Map<String,String> health() {
    String postgres=healthOf(() -> db.queryForObject("SELECT 1",Integer.class)==1);
    var status=new LinkedHashMap<String,String>();
    status.put("application","UP");
    status.put("postgres",postgres);
    status.put("redis",healthOf(() -> { try (var connection=redis.getConnection()) { return "PONG".equals(connection.ping()); } }));
    status.put("rabbitmq",events.enabled() ? healthOf(() -> rabbit.getQueueInfo("healthbridge.notifications")!=null) : "DISABLED");
    status.put("minio",healthOf(storage::healthy));
    status.put("liveness","UP");
    status.put("readiness",postgres);
    return status;
  }

  @GetMapping("/metrics")
  List<Metric> metrics() {
    var samples=new ArrayList<Metric>();
    for (Meter entry : metrics.getMeters()) {
      String name=entry.getId().getName();
      if (!name.startsWith("healthbridge.") && !name.equals("http.server.requests")
          && !name.startsWith("hikaricp.connections")) continue;
      var tags=new LinkedHashMap<String,String>();
      entry.getId().getTags().forEach(tag -> tags.put(tag.getKey(),tag.getValue()));
      var values=new LinkedHashMap<String,Double>();
      entry.measure().forEach(sample -> {
        if (Double.isFinite(sample.getValue()))
          values.put(sample.getStatistic().name().toLowerCase(java.util.Locale.ROOT),sample.getValue());
      });
      samples.add(new Metric(name,tags,values));
    }
    return samples.stream().limit(250).toList();
  }

  @GetMapping("/cache/statistics")
  Map<String,Number> cache() {
    double hits=countCache("hit"),misses=countCache("miss"),errors=countCache("failure");
    return Map.of("hits",hits,"misses",misses,"failures",errors,
        "hitRatio",hits+misses==0 ? 0 : hits/(hits+misses),"bypassed",countCache("bypass"));
  }

  private double countCache(String outcome) {
    return metrics.find("healthbridge.cache.requests").tag("outcome",outcome).counters().stream()
        .mapToDouble(io.micrometer.core.instrument.Counter::count).sum();
  }

  @GetMapping("/outbox/statistics")
  Map<String,Object> statistics() {
    Map<String,Long> states=db.query("""
        SELECT status,count(*) FROM outbox_events GROUP BY status
        """,(rs,i) -> Map.entry(rs.getString(1),rs.getLong(2))).stream()
        .collect(java.util.stream.Collectors.toMap(Map.Entry::getKey,Map.Entry::getValue));
    Long age=db.queryForObject("""
        SELECT coalesce(extract(epoch FROM clock_timestamp()-min(created_at))::bigint,0) FROM outbox_events
        WHERE status IN ('PENDING','PROCESSING')
        """,Long.class);
    var queues=new LinkedHashMap<String,Long>();
    if (events.enabled()) for (String consumer : BrokerTopology.CONSUMERS) {
      try {
        var queue=rabbit.getQueueInfo(BrokerTopology.PREFIX+consumer+".dlq");
        if (queue!=null) queues.put(consumer,queue.getMessageCount());
      } catch (org.springframework.amqp.AmqpException unavailable) { break; }
    }
    if (splitIdentity) try {
      var queue=rabbit.getQueueInfo("healthbridge.identity.projection.dlq");
      if (queue!=null) queues.put("identity-projection",queue.getMessageCount());
    } catch (org.springframework.amqp.AmqpException unavailable) { /* An absent count means unavailable. */ }
    return Map.of("states",states,"oldestPendingSeconds",age,"deadLetters",queues);
  }

  @GetMapping("/outbox")
  Page<Row> outbox(@RequestParam(defaultValue="0") @Min(0) int page,
      @RequestParam(defaultValue="20") @Min(1) @Max(100) int size) {
    return slice(db.query("""
        SELECT id,event_type,aggregate_type,status,attempt_count,created_at,next_attempt_at,last_error_code
        FROM outbox_events ORDER BY created_at DESC,id LIMIT ? OFFSET ?
        """,(r,i) -> new Row(r.getObject(1,UUID.class),r.getString(2),r.getString(3),r.getString(4),r.getInt(5),
        r.getObject(6,OffsetDateTime.class),r.getObject(7,OffsetDateTime.class),r.getString(8)),size+1,(long)page*size),page,size);
  }

  @GetMapping("/events/failed")
  Page<Failure> failures(@RequestParam(defaultValue="0") @Min(0) int page,
      @RequestParam(defaultValue="20") @Min(1) @Max(100) int size) {
    return slice(db.query("""
        SELECT o.id,o.event_type,'publisher' AS source,o.attempt_count AS attempts,o.next_attempt_at AS failed,
          o.last_error_code AS reason FROM outbox_events o WHERE o.status='FAILED'
        UNION ALL SELECT o.id,o.event_type,f.consumer_name,f.attempts,f.failed_at,f.failure_code
          FROM failed_event_deliveries f JOIN outbox_events o ON o.id=f.event_id
          WHERE f.replayed_at IS NULL AND NOT EXISTS (
            SELECT 1 FROM processed_events p WHERE p.event_id=f.event_id AND p.consumer_name=f.consumer_name)
        ORDER BY failed DESC,id LIMIT ? OFFSET ?
        """,(r,i) -> new Failure(r.getObject(1,UUID.class),r.getString(2),r.getString(3),r.getInt(4),
        r.getObject(5,OffsetDateTime.class),r.getString(6),!List.of("INVALID_EVENT","UNROUTABLE").contains(r.getString(6))),
        size+1,(long)page*size),page,size);
  }

  @GetMapping("/jobs")
  List<Map<String,Object>> jobs() {
    return db.queryForList("""
        SELECT 'research' AS kind,status,count(*) AS count FROM research_dataset_jobs GROUP BY status
        UNION ALL SELECT 'preauthorization',request_status,count(*) FROM insurance_preauthorization_requests GROUP BY request_status
        ORDER BY kind,status
        """);
  }

  @PostMapping("/events/{id}/replay")
  @ResponseStatus(HttpStatus.ACCEPTED)
  @Transactional
  void replay(Principal principal,@PathVariable UUID id) {
    if (!events.enabled()) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"Messaging is disabled.");
    UUID admin=UUID.fromString(principal.getName());
    record Target(String state,String route,UUID aggregate,int schema,String error) {}
    Target target=db.query("""
        SELECT status,routing_key,aggregate_id,schema_version,last_error_code FROM outbox_events WHERE id=? FOR UPDATE
        """,(r,i) -> new Target(r.getString(1),r.getString(2),r.getObject(3,UUID.class),r.getInt(4),r.getString(5)),id)
        .stream().findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,"Event unavailable."));
    boolean eligible=target.schema()==1 && !"INVALID_EVENT".equals(target.error()) && !"UNROUTABLE".equals(target.error())
        && Boolean.TRUE.equals(db.queryForObject("""
           SELECT NOT EXISTS (SELECT 1 FROM processed_events WHERE event_id=?)
             AND (?='FAILED' OR EXISTS (
               SELECT 1 FROM failed_event_deliveries WHERE event_id=? AND replayed_at IS NULL
                 AND failure_code IN ('RETRY_EXHAUSTED','RETRY_PUBLISH_FAILED')))
           """,Boolean.class,id,target.state(),id));
    if (!eligible || !current(id,target.route(),target.aggregate()))
      throw new ResponseStatusException(HttpStatus.CONFLICT,"This event cannot be safely replayed.");
    db.update("""
        UPDATE outbox_events SET status='PENDING',attempt_count=0,next_attempt_at=clock_timestamp(),
          claim_token=NULL,lease_until=NULL,last_error_code=NULL WHERE id=?
        """,id);
    db.update("UPDATE failed_event_deliveries SET replayed_at=clock_timestamp() WHERE event_id=? AND replayed_at IS NULL",id);
    String correlation=MDC.get("correlationId");
    db.update("INSERT INTO event_replay_audit(event_id,administrator_id,correlation_id) VALUES (?,?,?)",id,admin,
        correlation==null ? UUID.randomUUID() : UUID.fromString(correlation));
  }

  private boolean current(UUID event,String route,UUID resource) {
    String sql;
    Object parameter=resource;
    if (route.startsWith("notification.")) {
      parameter=event;
      sql="""
          SELECT EXISTS (SELECT 1 FROM notification_intents i JOIN users u ON u.id=i.recipient_id
            WHERE i.event_id=? AND u.status='ACTIVE' AND i.created_at>now()-interval '7 days'
              AND (i.notification_type<>'WAITLIST_OFFER' OR EXISTS(SELECT 1 FROM waitlist_entries w
                WHERE w.id=i.resource_id AND w.status='OFFERED' AND w.offer_expires_at>clock_timestamp())))
          """;
    } else if (route.equals("research.dataset.requested")) sql="""
        SELECT EXISTS(SELECT 1 FROM research_dataset_jobs j JOIN research_datasets d ON d.id=j.dataset_id
          JOIN research_projects p ON p.id=d.project_id JOIN researcher_profiles r ON r.user_id=p.researcher_id
          JOIN users u ON u.id=r.user_id WHERE j.dataset_id=? AND j.status='PENDING'
            AND r.verification_status='APPROVED' AND u.status='ACTIVE' AND p.status='ACTIVE'
            AND p.current_version=d.project_version AND p.ends_at>clock_timestamp())
        """;
    else if (route.equals("insurance.preauthorization.requested")) sql="""
        SELECT EXISTS(SELECT 1 FROM insurance_preauthorization_requests a JOIN users u ON u.id=a.patient_id
          WHERE a.id=? AND a.request_status='REQUESTED' AND a.expires_at>clock_timestamp() AND u.status='ACTIVE')
        """;
    else return route.startsWith("operations.");
    return Boolean.TRUE.equals(db.queryForObject(sql,Boolean.class,parameter));
  }

  private static String healthOf(java.util.function.BooleanSupplier check) {
    try { return check.getAsBoolean() ? "UP" : "DOWN"; }
    catch (RuntimeException failure) { return "DOWN"; }
  }

  private static <T> Page<T> slice(List<T> rows,int page,int size) {
    return new Page<>(rows.subList(0,Math.min(size,rows.size())),page,rows.size()>size);
  }
}
