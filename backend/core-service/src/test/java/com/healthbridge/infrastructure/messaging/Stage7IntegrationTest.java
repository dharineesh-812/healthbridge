
package com.healthbridge.infrastructure.messaging;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import com.fasterxml.jackson.core.type.TypeReference;
import com.healthbridge.appointment.InAppNotifications;
import com.healthbridge.infrastructure.cache.ReferenceCache;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import jakarta.servlet.http.Cookie;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.RabbitMQContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

@SpringBootTest(properties={"HEALTHBRIDGE_JWT_SECRET=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
    "HEALTHBRIDGE_ADMIN_EMAIL=","HEALTHBRIDGE_ADMIN_PASSWORD=","HEALTHBRIDGE_RESEARCH_DEV_SEED=false",
    "healthbridge.cache.enabled=true","healthbridge.cache.ttl.doctor=1","healthbridge.messaging.enabled=true",
    "healthbridge.appointments.scheduling-enabled=false","healthbridge.research.jobs-enabled=false",
    "healthbridge.rate-limit.enabled=true","healthbridge.rate-limit.doctor-search=8","healthbridge.rate-limit.login=4",
    "healthbridge.messaging.poll-ms=600000","healthbridge.messaging.retry-1-ms=150",
    "healthbridge.messaging.retry-2-ms=150","healthbridge.messaging.retry-3-ms=150"})
@AutoConfigureMockMvc
@Testcontainers
class Stage7IntegrationTest {
  @Container static final PostgreSQLContainer<?> pg=new PostgreSQLContainer<>("postgres:17");
  @Container static final GenericContainer<?> redis=new GenericContainer<>(DockerImageName.parse("redis:7.4.7-alpine"))
      .withExposedPorts(6379).waitingFor(Wait.forLogMessage(".*Ready to accept connections.*\\n",1));
  @Container static final RabbitMQContainer rabbit=new RabbitMQContainer(DockerImageName.parse("rabbitmq:4.1.4-management"))
      .withAdminUser("stage7").withAdminPassword("synthetic-stage7-test");

  @DynamicPropertySource static void properties(DynamicPropertyRegistry p) {
    p.add("spring.datasource.url",pg::getJdbcUrl);
    p.add("spring.datasource.username",pg::getUsername);
    p.add("spring.datasource.password",pg::getPassword);
    p.add("spring.data.redis.host",redis::getHost);
    p.add("spring.data.redis.port",() -> redis.getMappedPort(6379));
    p.add("spring.data.redis.password",() -> "");
    p.add("spring.rabbitmq.host",rabbit::getHost);
    p.add("spring.rabbitmq.port",rabbit::getAmqpPort);
    p.add("spring.rabbitmq.virtual-host",() -> "/");
    p.add("spring.rabbitmq.username",rabbit::getAdminUsername);
    p.add("spring.rabbitmq.password",rabbit::getAdminPassword);
  }

  @Autowired JdbcTemplate db;
  @Autowired InAppNotifications notices;
  @Autowired OutboxRepository outbox;
  @Autowired OutboxPublisher publisher;
  @Autowired BrokerPublisher broker;
  @Autowired EventEffects effects;
  @Autowired ConnectionFactory connections;
  @Autowired TransactionTemplate tx;
  @Autowired ReferenceCache cache;
  @Autowired MockMvc http;

  @Test void committedGenerationInvalidatesCacheAndRedisOutageFallsBack() throws Exception {
    var type=new TypeReference<String>() {};
    String key=UUID.randomUUID().toString();
    AtomicInteger loads=new AtomicInteger();
    assertEquals("1",cache.get(ReferenceCache.Region.DOCTOR,key,type,() -> Integer.toString(loads.incrementAndGet())));
    assertEquals("1",cache.get(ReferenceCache.Region.DOCTOR,key,type,() -> Integer.toString(loads.incrementAndGet())));
    assertEquals("2",cache.get(ReferenceCache.Region.DOCTOR,key+"isolated",type,() -> Integer.toString(loads.incrementAndGet())));
    tx.executeWithoutResult(status -> {
      db.update("UPDATE cache_generations SET generation=generation+1 WHERE namespace='directory'");
      status.setRollbackOnly();
    });
    assertEquals("1",cache.get(ReferenceCache.Region.DOCTOR,key,type,() -> Integer.toString(loads.incrementAndGet())));
    db.update("UPDATE cache_generations SET generation=generation+1 WHERE namespace='directory'");
    assertEquals("3",cache.get(ReferenceCache.Region.DOCTOR,key,type,() -> Integer.toString(loads.incrementAndGet())));
    Thread.sleep(1200);
    assertEquals("4",cache.get(ReferenceCache.Region.DOCTOR,key,type,() -> Integer.toString(loads.incrementAndGet())));
    var docker=redis.getDockerClient();
    docker.pauseContainerCmd(redis.getContainerId()).exec();
    try {
      assertEquals("database",cache.get(ReferenceCache.Region.DOCTOR,key,type,() -> "database"));
      http.perform(get("/api/v1/doctors").servletPath("/api/v1/doctors")
          .with(r -> {r.setRemoteAddr("192.0.2.79");return r;})).andExpect(status().isOk());
      for (int i=0;i<4;i++) {
        var response=http.perform(post("/api/v1/auth/login").servletPath("/api/v1/auth/login")
            .with(r -> {r.setRemoteAddr("192.0.2.80");return r;})
            .contentType("application/json").content("{\"email\":\"stage7@example.test\",\"password\":\"synthetic\"}")
            .header("X-XSRF-TOKEN","csrf-stage7").cookie(new Cookie("XSRF-TOKEN","csrf-stage7"))).andReturn();
        if (i>=2) assertEquals(429,response.getResponse().getStatus());
      }
    } finally { docker.unpauseContainerCmd(redis.getContainerId()).exec(); }
    Thread.sleep(2150);
    assertEquals("recovered",cache.get(ReferenceCache.Region.DOCTOR,key,type,() -> "recovered"));
    assertEquals("recovered",cache.get(ReferenceCache.Region.DOCTOR,key,type,() -> "unexpected reload"));
    AtomicInteger concurrentLoads=new AtomicInteger();
    try (var pool=Executors.newFixedThreadPool(4)) {
      var readers=new ArrayList<java.util.concurrent.Future<String>>();
      for (int i=0;i<4;i++) readers.add(pool.submit(() -> cache.get(ReferenceCache.Region.DOCTOR,key+"burst",type,() -> {
        concurrentLoads.incrementAndGet();
        java.util.concurrent.locks.LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(60));
        return "coalesced";
      })));
      for (var reader : readers) assertEquals("coalesced",reader.get(5,TimeUnit.SECONDS));
      assertEquals(1,concurrentLoads.get());
    }
  }

  @Test void concurrentRequestsReachExactlyTheConfiguredDistributedBudget() throws Exception {
    // Avoid running a sixty-second bucket assertion on a minute boundary.
    while (Instant.now().getEpochSecond()%60>=56) Thread.sleep(200);
    try (var pool=Executors.newFixedThreadPool(8)) {
      var requests=new ArrayList<java.util.concurrent.Future<Integer>>();
      for (int i=0;i<16;i++) requests.add(pool.submit(() -> http.perform(get("/api/v1/doctors").servletPath("/api/v1/doctors")
          .with(r -> {r.setRemoteAddr("192.0.2.182");return r;})).andReturn().getResponse().getStatus()));
      var statuses=new ArrayList<Integer>();
      for (var request : requests) statuses.add(request.get(12,TimeUnit.SECONDS));
      assertEquals(8,statuses.stream().filter(code -> code==200).count());
      assertEquals(8,statuses.stream().filter(code -> code==429).count());
    }
  }

  @Test void atomicNotificationsSurviveBrokerOutageAndDuplicateDelivery() throws Exception {
    UUID patient=user("PATIENT");
    UUID rolledBack=UUID.randomUUID();
    tx.executeWithoutResult(status -> {
      notices.add(patient,"BOOKING","Synthetic test rollback","Fixture",rolledBack,OffsetDateTime.now());
      status.setRollbackOnly();
    });
    assertEquals(0,count("SELECT count(*) FROM outbox_events WHERE aggregate_id=?",rolledBack));
    assertEquals(0,count("SELECT count(*) FROM notification_intents WHERE resource_id=?",rolledBack));
    UUID appointment=UUID.randomUUID();
    notices.add(patient,"BOOKING","Synthetic test event","Fixture",appointment,OffsetDateTime.now());
    UUID event=event(appointment);
    assertEquals(1,count("SELECT count(*) FROM notification_intents WHERE event_id=?",event));
    assertEquals(0,count("SELECT count(*) FROM notifications WHERE resource_id=?",appointment));
    assertEquals(0,rabbit.execInContainer("rabbitmqctl","stop_app").getExitCode());
    try {
      publisher.run();
      assertEquals("PENDING",db.queryForObject("SELECT status FROM outbox_events WHERE id=?",String.class,event));
    } finally { assertEquals(0,rabbit.execInContainer("rabbitmqctl","start_app").getExitCode()); }
    await(() -> queue("healthbridge.notifications")>=0);
    db.update("UPDATE outbox_events SET next_attempt_at=now() WHERE id=?",event);
    publisher.run();
    await(() -> count("SELECT count(*) FROM notifications WHERE resource_id=?",appointment)==1);
    broker.publish(BrokerTopology.EVENTS,"notification.booking",outbox.find(event),0);
    broker.publish(BrokerTopology.EVENTS,"notification.booking",outbox.find(event),0);
    await(() -> queue("healthbridge.notifications")==0);
    assertEquals(1,count("SELECT count(*) FROM notifications WHERE resource_id=?",appointment));
    assertEquals(1,count("SELECT count(*) FROM processed_events WHERE event_id=?",event));
    assertThrows(BrokerPublisher.PublicationFailure.class,
        () -> broker.publish(BrokerTopology.EVENTS,"unroutable.fixture",outbox.find(event),0));
  }

  @Test void concurrentClaimersRecoverPublicationWithoutDuplicatingConsumerEffects() throws Exception {
    UUID appointment=UUID.randomUUID();
    notices.add(user("PATIENT"),"BOOKING","Synthetic claim test","Fixture",appointment,OffsetDateTime.now());
    UUID key=event(appointment);
    var start=new CountDownLatch(1);
    List<OutboxRepository.Claimed> claims=new ArrayList<>();
    try (var pool=Executors.newFixedThreadPool(2)) {
      java.util.concurrent.Callable<List<OutboxRepository.Claimed>> contender=() -> {
        assertTrue(start.await(5,TimeUnit.SECONDS));
        return outbox.claim(20,180,10);
      };
      var first=pool.submit(contender);
      var second=pool.submit(contender);
      start.countDown();
      claims.addAll(first.get(10,TimeUnit.SECONDS));
      claims.addAll(second.get(10,TimeUnit.SECONDS));
    }
    var matches=claims.stream().filter(row -> row.event().eventId().equals(key)).toList();
    assertEquals(1,matches.size());
    var interrupted=matches.getFirst();
    // Publishing without the final state update leaves the same durable state as a stopped publisher.
    broker.publish(BrokerTopology.EVENTS,interrupted.route(),interrupted.event(),0);
    broker.publish(BrokerTopology.EVENTS,interrupted.route(),interrupted.event(),0);
    await(() -> count("SELECT count(*) FROM notifications WHERE resource_id=?",appointment)==1);
    assertEquals("PROCESSING",db.queryForObject("SELECT status FROM outbox_events WHERE id=?",String.class,key));
    db.update("UPDATE outbox_events SET lease_until=now()-interval '1 second' WHERE id=?",key);
    publisher.run();
    await(() -> queue("healthbridge.notifications")==0);
    assertFalse(outbox.published(interrupted));
    assertEquals("PUBLISHED",db.queryForObject("SELECT status FROM outbox_events WHERE id=?",String.class,key));
    assertEquals(1,count("SELECT count(*) FROM notifications WHERE resource_id=?",appointment));
    assertEquals(1,count("SELECT count(*) FROM processed_events WHERE event_id=?",key));
  }

  @Test void durableDeliverySurvivesConsumerDisconnectAndBrokerRestart() throws Exception {
    UUID appointment=UUID.randomUUID();
    notices.add(user("PATIENT"),"BOOKING","Synthetic reconnect test","Fixture",appointment,OffsetDateTime.now());
    UUID key=event(appointment);
    var claim=outbox.claim(20,180,10).stream().filter(row -> row.event().eventId().equals(key)).findFirst().orElseThrow();
    var event=claim.event();
    String queue="stage7.reconnect."+key;
    var client=new com.rabbitmq.client.ConnectionFactory();
    client.setHost(rabbit.getHost());
    client.setPort(rabbit.getAmqpPort());
    client.setUsername(rabbit.getAdminUsername());
    client.setPassword(rabbit.getAdminPassword());
    client.setAutomaticRecoveryEnabled(false);
    var interrupted=client.newConnection();
    try {
      var channel=interrupted.createChannel();
      channel.queueDeclare(queue,true,false,false,null);
      channel.queueBind(queue,BrokerTopology.EVENTS,queue);
      broker.publish(BrokerTopology.EVENTS,queue,event,0);
      assertNotNull(channel.basicGet(queue,false));
      assertTrue(effects.processDatabase(event,"notifications"));
    } finally { interrupted.abort(); }
    assertEquals(0,rabbit.execInContainer("rabbitmqctl","stop_app").getExitCode());
    assertEquals(0,rabbit.execInContainer("rabbitmqctl","start_app").getExitCode());
    try (var restarted=client.newConnection(); var channel=restarted.createChannel()) {
      var delivery=channel.basicGet(queue,false);
      assertNotNull(delivery);
      assertTrue(delivery.getEnvelope().isRedeliver());
      assertFalse(effects.processDatabase(event,"notifications"));
      channel.basicAck(delivery.getEnvelope().getDeliveryTag(),false);
      assertNull(channel.basicGet(queue,false));
      channel.queueDelete(queue);
    }
    assertTrue(outbox.published(claim));
    assertEquals(1,count("SELECT count(*) FROM notifications WHERE resource_id=?",appointment));
  }

  @Test void claimsAreFencedAndRetryExhaustionCanBeReplayedByAnAdministrator() throws Exception {
    UUID patient=user("PATIENT");
    UUID administrator=user("ADMIN");
    UUID appointment=UUID.randomUUID();
    notices.add(patient,"BOOKING","Synthetic retry event","Fixture",appointment,OffsetDateTime.now());
    UUID key=event(appointment);
    var old=outbox.claim(20,180,10).stream().filter(row -> row.event().eventId().equals(key)).findFirst().orElseThrow();
    assertTrue(outbox.claim(20,180,10).stream().noneMatch(row -> row.event().eventId().equals(key)));
    db.update("UPDATE outbox_events SET lease_until=now()-interval '1 second' WHERE id=?",key);
    var recovered=outbox.claim(20,180,10).stream().filter(row -> row.event().eventId().equals(key)).findFirst().orElseThrow();
    assertFalse(outbox.published(old));
    assertNotEquals(old.token(),recovered.token());
    db.execute("""
        CREATE FUNCTION stage7_reject_fixture_notification() RETURNS trigger LANGUAGE plpgsql AS $$
        BEGIN
          IF NEW.title='Synthetic retry event' THEN RAISE EXCEPTION 'Synthetic consumer rollback' USING ERRCODE='40001'; END IF;
          RETURN NEW;
        END $$;
        CREATE TRIGGER stage7_fail_notification BEFORE INSERT ON notifications
        FOR EACH ROW EXECUTE FUNCTION stage7_reject_fixture_notification();
        """);
    try {
      broker.publish(BrokerTopology.EVENTS,recovered.route(),recovered.event(),0);
      assertTrue(outbox.published(recovered));
      await(() -> count("SELECT count(*) FROM failed_event_deliveries WHERE event_id=? AND attempts=4",key)==1);
      assertEquals(0,count("SELECT count(*) FROM notifications WHERE resource_id=?",appointment));
      assertEquals(0,count("SELECT count(*) FROM processed_events WHERE event_id=?",key));
      await(() -> queue("healthbridge.notifications.dlq")>0);
    } finally {
      db.execute("DROP TRIGGER stage7_fail_notification ON notifications; DROP FUNCTION stage7_reject_fixture_notification()");
    }
    var replay="/api/v1/admin/system/events/"+key+"/replay";
    http.perform(auth(post(replay),patient)).andExpect(status().isForbidden());
    http.perform(auth(get("/api/v1/admin/system/health"),administrator)).andExpect(status().isOk());
    http.perform(auth(post(replay),administrator)).andExpect(status().isAccepted());
    publisher.run();
    await(() -> count("SELECT count(*) FROM notifications WHERE resource_id=?",appointment)==1);
    assertEquals(1,count("SELECT count(*) FROM event_replay_audit WHERE event_id=?",key));
    http.perform(auth(post(replay),administrator)).andExpect(status().isConflict());
  }

  private UUID event(UUID resource) {
    return db.queryForObject("SELECT id FROM outbox_events WHERE aggregate_id=?",UUID.class,resource);
  }
  private int count(String sql,UUID id) { return db.queryForObject(sql,Integer.class,id); }

  private long queue(String name) {
    try {
      var info=new RabbitAdmin(connections).getQueueInfo(name);
      return info==null ? -1 : info.getMessageCount();
    } catch (org.springframework.amqp.AmqpException unavailable) { return -1; }
  }

  private static void await(BooleanSupplier check) throws Exception {
    Instant end=Instant.now().plus(Duration.ofSeconds(35));
    while (!check.getAsBoolean()) {
      assertTrue(Instant.now().isBefore(end),"Timed out waiting for background processing");
      Thread.sleep(150);
    }
  }

  private UUID user(String role) {
    UUID id=UUID.randomUUID();
    db.update("INSERT INTO users(id,email,password_hash,role,status) VALUES (?,?,'synthetic',?,'ACTIVE')",
        id,id+"@example.test",role);
    return id;
  }

  private MockHttpServletRequestBuilder auth(MockHttpServletRequestBuilder builder,UUID id) throws Exception {
    var claims=new JWTClaimsSet.Builder().issuer("healthbridge").subject(id.toString()).claim("purpose","access")
        .issueTime(new Date()).expirationTime(Date.from(Instant.now().plusSeconds(120))).build();
    var jwt=new SignedJWT(new JWSHeader(JWSAlgorithm.HS256),claims);
    jwt.sign(new MACSigner(new byte[32]));
    return builder.header("Authorization","Bearer "+jwt.serialize())
        .header("X-XSRF-TOKEN","csrf-stage7").cookie(new Cookie("XSRF-TOKEN","csrf-stage7"));
  }
}
