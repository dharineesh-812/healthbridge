
package com.healthbridge.research;

import static com.healthbridge.research.ResearchModels.*;
import static com.healthbridge.research.ResearchProjects.*;
import static com.healthbridge.research.ResearchConsent.earlier;
import com.healthbridge.storage.ObjectStorageService;
import com.healthbridge.infrastructure.messaging.DomainEvents;
import com.healthbridge.infrastructure.ScheduledLeases;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
class ResearchDatasetWorker {
  private record Contributor(Member member,Candidate candidate,Set<Category> scope,boolean export) {}
  private record Work(Project project,Dataset dataset,List<Contributor> contributors,int retention,boolean export,
      UUID token,String objectKey) {}
  private record Release(Snapshot snapshot,Map<Category,Map<String,Integer>> counts) {}
  private final JdbcTemplate db;
  private final TransactionTemplate tx;
  private final ResearchAuthorizationService auth;
  private final ResearchProjects projects;
  private final ResearchConsent consent;
  private final ResearchCohort cohort;
  private final ResearchDatasets datasets;
  private final ResearchPrivacyService privacy;
  private final ResearchAudit audit;
  private final ObjectStorageService storage;
  private final boolean enabled;
  private final DomainEvents events;
  private final MeterRegistry metrics;
  private final int leaseSeconds;
  private final ScheduledLeases leases;

  ResearchDatasetWorker(JdbcTemplate db,TransactionTemplate tx,ResearchAuthorizationService auth,ResearchProjects projects,
      ResearchConsent consent,ResearchCohort cohort,ResearchDatasets datasets,ResearchPrivacyService privacy,
      ResearchAudit audit,ObjectStorageService storage,DomainEvents events,MeterRegistry metrics,ScheduledLeases leases,
      @Value("${healthbridge.research.lease-seconds:300}") int leaseSeconds,
      @Value("${healthbridge.research.jobs-enabled:true}") boolean enabled) {
    this.db = db;
    this.tx = tx;
    this.auth = auth;
    this.projects = projects;
    this.consent = consent;
    this.cohort = cohort;
    this.datasets = datasets;
    this.privacy = privacy;
    this.audit = audit;
    this.storage = storage;
    this.enabled = enabled;
    this.events = events;
    this.metrics = metrics;
    this.leaseSeconds = Math.max(60,leaseSeconds);
    this.leases=leases;
  }

  @Scheduled(fixedDelayString="${healthbridge.research.worker-delay-ms:2000}",scheduler="researchScheduler")
  void tick() {
    if (!enabled) return;
    List<UUID> pending = db.query("""
        SELECT j.dataset_id FROM research_dataset_jobs j WHERE j.status='PENDING'
          AND (NOT ? OR NOT EXISTS (SELECT 1 FROM outbox_events o
            WHERE o.aggregate_id=j.dataset_id AND o.routing_key='research.dataset.requested'))
        ORDER BY j.requested_at,j.dataset_id LIMIT 1
        """,(rs,i) -> rs.getObject(1,UUID.class),events.enabled());
    if (pending.isEmpty()) return;
    UUID id=pending.getFirst();
    if (!events.enabled()) process(id);
    else tx.executeWithoutResult(status -> {
      Dataset dataset=datasets.get(id);
      auth.project(dataset.projectId(),true);
      if (Boolean.TRUE.equals(db.queryForObject("""
          SELECT NOT EXISTS (SELECT 1 FROM outbox_events WHERE aggregate_id=? AND routing_key='research.dataset.requested')
          """,Boolean.class,id))) datasets.queue(id,dataset.projectVersion());
    });
  }

  void process(UUID id) {
    Dataset dataset = datasets.get(id);
    if (dataset == null) return;
    boolean uploaded = false;
    Work work = tx.execute(status -> begin(dataset));
    if (work == null) return;
    Timer.Sample timer=Timer.start(metrics);
    try {
      Map<Category,Map<String,Integer>> counts = new EnumMap<>(Category.class);
      for (Category category : work.dataset().categories()) {
        Map<String,Integer> categories = new HashMap<>();
        List<Candidate> permitted=work.contributors().stream().filter(contributor -> contributor.scope().contains(category))
            .map(Contributor::candidate).toList();
        cohort.values(category,permitted,work.project()).forEach(label -> categories.merge(label,1,Integer::sum));
        counts.put(category,categories);
      }
      Snapshot snapshot = privacy.protect(work.contributors().size(),counts);
      if (snapshot.participantBand() == null || snapshot.charts().stream().allMatch(Chart::suppressed)) {
        tx.executeWithoutResult(status -> fail(work,"COHORT_SUPPRESSED"));
        return;
      }
      byte[] bytes = projects.encode(snapshot).getBytes(StandardCharsets.UTF_8);
      storage.uploadObject(work.objectKey(),new ByteArrayInputStream(bytes),bytes.length,"application/json");
      uploaded = true;
      boolean published = Boolean.TRUE.equals(tx.execute(status -> publish(work,new Release(snapshot,counts),bytes)));
      if (published) uploaded = false;
    } catch (IllegalArgumentException invalid) {
      tx.executeWithoutResult(status -> fail(work,"PRIVACY_VALIDATION"));
    } catch (com.healthbridge.storage.StorageUnavailable unavailable) {
      // Keep the claim recoverable on a broker-backed deployment.
      if (events.enabled()) {
        tx.executeWithoutResult(status -> {
          auth.project(dataset.projectId(),true);
          defer(work.objectKey());
          db.update("""
              UPDATE research_dataset_jobs SET lease_until=clock_timestamp()
              WHERE dataset_id=? AND status='RUNNING' AND claim_token=?
              """,id,work.token());
        });
      } else tx.executeWithoutResult(status -> fail(work,"STORAGE_UNAVAILABLE"));
    } catch (RuntimeException unavailable) {
      tx.executeWithoutResult(status -> fail(work,"GENERATION_FAILED"));
    } finally {
      if (uploaded) remove(work.objectKey(),id);
      timer.stop(metrics.timer("healthbridge.research.generation"));
    }
  }

  private Work begin(Dataset dataset) {
    Project project = auth.project(dataset.projectId(),true);
    if (!available(project,dataset)) { fail(dataset,"PROJECT_UNAVAILABLE"); return null; }
    UUID token=UUID.randomUUID();
    List<Integer> claims = db.query("""
        UPDATE research_dataset_jobs SET status='RUNNING',started_at=now(),claim_token=?,attempt_count=attempt_count+1,
          lease_until=clock_timestamp()+make_interval(secs=>?)
        WHERE dataset_id=? AND status='PENDING' RETURNING attempt_count
        """,(r,i) -> r.getInt(1),token,leaseSeconds,dataset.id());
    if (claims.isEmpty()) return null;
    String key=ResearchDatasets.key(dataset.id());
    if (claims.getFirst()>1) {
      key="research/"+dataset.id()+"-"+token+".json";
      db.update("UPDATE research_datasets SET object_key=?,purged_at=NULL WHERE id=?",key,dataset.id());
    }
    Version revision = projects.version(project.id(),project.version());
    return new Work(project,dataset,contributors(project,dataset.categories()),revision.proposal().retentionDays(),dataset.exportAllowed(),token,key);
  }

  private List<Contributor> contributors(Project project,Set<Category> categories) {
    Map<UUID,Candidate> eligible = consent.candidates(project).stream().collect(Collectors.toMap(Candidate::id,Function.identity()));
    return db.query("""
        SELECT id,patient_id,expires_at,scope,export_allowed FROM research_consents
        WHERE project_id=? AND version=? AND status='GRANTED' AND expires_at>now() ORDER BY id
        """,(rs,i) -> {
          UUID patient = rs.getObject(2,UUID.class);
          Set<Category> scope = readScope(rs.getArray(4));
          scope.retainAll(categories);
          return new Contributor(new Member(rs.getObject(1,UUID.class),patient,rs.getObject(3,OffsetDateTime.class)),
              eligible.get(patient),scope,rs.getBoolean(5));
        },project.id(),project.version()).stream().filter(c -> c.candidate()!=null && !c.scope().isEmpty()).toList();
  }

  private boolean publish(Work work,Release release,byte[] bytes) {
    Dataset dataset = work.dataset();
    Project project = auth.project(dataset.projectId(),true);
    if (!ownsClaim(work,true) || !available(project,dataset) || !"GENERATING".equals(datasets.get(dataset.id()).status())) return false;
    Set<Contributor> valid = new HashSet<>(contributors(project,dataset.categories()));
    if (!valid.containsAll(work.contributors()) || work.contributors().stream().anyMatch(
        c -> !c.member().expiresAt().isAfter(OffsetDateTime.now()))) {
      fail(work,"CONSENT_CHANGED");
      return false;
    }

    Set<UUID> patients = work.contributors().stream().map(c -> c.member().patient()).collect(Collectors.toSet());
    record Prior(UUID id,Release release) {}
    List<Prior> history = db.query("""
        SELECT id,release_summary::text FROM research_datasets WHERE project_id=? AND release_summary IS NOT NULL
        ORDER BY dataset_version DESC LIMIT 21
        """,(rs,i) -> new Prior(rs.getObject(1,UUID.class),projects.decode(rs.getString(2),Release.class)),project.id());
    if (history.size() >= 20) { fail(work,"RELEASE_LIMIT"); return false; }
    for (Prior prior : history) {
      Set<UUID> old = new HashSet<>(db.query("""
          SELECT c.patient_id FROM research_dataset_members m JOIN research_consents c ON c.id=m.consent_id WHERE m.dataset_id=?
          """,(rs,i) -> rs.getObject(1,UUID.class),prior.id()));
      int difference = (int)(patients.stream().filter(p -> !old.contains(p)).count()
          + old.stream().filter(p -> !patients.contains(p)).count());
      if (!privacy.safeRevision(release.snapshot(),prior.release().snapshot(),difference,release.counts(),prior.release().counts())) {
        fail(work,"OVERLAP_SUPPRESSED");
        return false;
      }
    }

    for (Contributor contributor : work.contributors()) {
      db.update("""
          INSERT INTO research_dataset_members(dataset_id,project_id,project_version,consent_id) VALUES (?,?,?,?)
          """,dataset.id(),project.id(),project.version(),contributor.member().consent());
    }
    OffsetDateTime now = OffsetDateTime.now();
    OffsetDateTime expires = earlier(now.plusDays(work.retention()),project.end());
    for (Contributor contributor : work.contributors()) expires = earlier(expires,contributor.member().expiresAt());
    boolean export = work.export() && work.contributors().stream().allMatch(Contributor::export);
    db.update("""
        UPDATE research_datasets SET status='AVAILABLE',generated_at=?,expires_at=?,checksum=?,release_summary=?::jsonb,
        export_allowed=? WHERE id=?
        """,now,expires,ResearchDatasets.checksum(bytes),projects.encode(release),export,dataset.id());
    db.update("""
        UPDATE research_dataset_jobs SET status='COMPLETED',finished_at=now(),claim_token=NULL,lease_until=NULL WHERE dataset_id=?
        """,dataset.id());
    audit.record(project.owner(),project.id(),dataset.id(),"DATASET_PUBLISHED");
    projects.notice(project.owner(),"RESEARCH_DATASET_READY","A research dataset is available.",project.id());
    return true;
  }

  private boolean available(Project project,Dataset dataset) {
    if (!"ACTIVE".equals(project.status()) || project.version()!=dataset.projectVersion() || !project.end().isAfter(OffsetDateTime.now()))
      return false;
    try { auth.researcher(project.owner()); return true; }
    catch (org.springframework.web.server.ResponseStatusException denied) { return false; }
  }

  private boolean ownsClaim(Work work,boolean live) {
    return Boolean.TRUE.equals(db.queryForObject("""
        SELECT EXISTS(SELECT 1 FROM research_dataset_jobs WHERE dataset_id=? AND status='RUNNING'
          AND claim_token=? AND (NOT ? OR lease_until>clock_timestamp()))
        """,Boolean.class,work.dataset().id(),work.token(),live));
  }

  private void fail(Work work,String reason) {
    auth.project(work.dataset().projectId(),true);
    if (ownsClaim(work,false)) fail(work.dataset(),reason);
  }

  private void fail(Dataset dataset,String reason) {
    auth.project(dataset.projectId(),true);
    if (db.update("UPDATE research_datasets SET status='FAILED' WHERE id=? AND status='GENERATING'",dataset.id()) == 0)
      return;
    db.update("""
        UPDATE research_dataset_jobs SET status='FAILED',failure_code=?,finished_at=now(),claim_token=NULL,lease_until=NULL
        WHERE dataset_id=?
        """,reason,dataset.id());
    metrics.counter("healthbridge.research.jobs","outcome","failed").increment();
    audit.append(null,dataset.projectId(),dataset.id(),"GENERATION_FAILED","FAILED");
  }

  @Scheduled(fixedDelayString="${healthbridge.research.cleanup-delay-ms:60000}",scheduler="researchScheduler")
  void maintainScheduled() { if (enabled) leases.run("research-maintenance",300,this::maintenance); }

  void maintenance() {
    if (!enabled) return;
    List<UUID> expiredProjects = db.query("""
        SELECT id FROM research_projects WHERE status IN ('APPROVED','ACTIVE') AND ends_at<=now() ORDER BY ends_at LIMIT 100
        """,(rs,i) -> rs.getObject(1,UUID.class));
    for (UUID id : expiredProjects) tx.executeWithoutResult(status -> {
      Project project = auth.project(id,true);
      if (Set.of("APPROVED","ACTIVE").contains(project.status()) && !project.end().isAfter(OffsetDateTime.now())) {
        projects.setStatus(id,"EXPIRED");
        projects.invalidate(id,"EXPIRED",null);
        audit.record(null,id,id,"PROJECT_EXPIRED");
        projects.notice(project.owner(),"RESEARCH_PROJECT_EXPIRED","A research project reached its end date.",id);
      }
    });
    for (UUID id : db.query("""
        SELECT DISTINCT project_id FROM research_consents WHERE status='GRANTED' AND expires_at<=now() LIMIT 100
        """,(rs,i) -> rs.getObject(1,UUID.class))) tx.executeWithoutResult(status -> expireConsents(id));
    db.update("""
        UPDATE research_consent_requests SET status='EXPIRED',resolved_at=now()
        WHERE status='PENDING' AND expires_at<=now()
        """);
    List<UUID> stale = db.query("""
        SELECT dataset_id FROM research_dataset_jobs WHERE status='RUNNING'
          AND coalesce(lease_until,started_at+interval '15 minutes')<=clock_timestamp() LIMIT 100
        """,(rs,i) -> rs.getObject(1,UUID.class));
    for (UUID id : stale) tx.executeWithoutResult(status -> {
      Dataset dataset = datasets.get(id);
      if (dataset==null) return;
      Project project=auth.project(dataset.projectId(),true);
      if (!available(project,dataset)) { fail(dataset,"PROJECT_UNAVAILABLE"); return; }
      var attempts=db.query("""
          SELECT attempt_count FROM research_dataset_jobs WHERE dataset_id=? AND status='RUNNING'
            AND coalesce(lease_until,started_at+interval '15 minutes')<=clock_timestamp()
          """,(r,i) -> r.getInt(1),id);
      if (attempts.isEmpty()) return;
      if (attempts.getFirst()>=3) { fail(dataset,"WORKER_TIMEOUT"); return; }
      defer(db.queryForObject("SELECT object_key FROM research_datasets WHERE id=?",String.class,id));
      db.update("""
          UPDATE research_dataset_jobs SET status='PENDING',claim_token=NULL,lease_until=NULL,
            attempt_count=greatest(attempt_count,1) WHERE dataset_id=?
          """,id);
      datasets.queue(id,dataset.projectVersion());
    });
    List<UUID> expiredDatasets = db.query("""
        SELECT id FROM research_datasets WHERE status='AVAILABLE' AND expires_at<=now() LIMIT 100
        """,(rs,i) -> rs.getObject(1,UUID.class));
    for (UUID id : expiredDatasets) tx.executeWithoutResult(status -> {
      Dataset dataset = datasets.get(id);
      auth.project(dataset.projectId(),true);
      db.update("""
          UPDATE research_datasets SET status='EXPIRED' WHERE id=? AND status='AVAILABLE' AND expires_at<=now()
          """,id);
    });
    db.query("""
        SELECT d.id,d.object_key FROM research_datasets d JOIN research_dataset_jobs j ON d.id=j.dataset_id
        WHERE d.status IN ('INVALIDATED','FAILED','EXPIRED') AND d.object_key IS NOT NULL AND d.purged_at IS NULL
          AND j.finished_at < now()-interval '15 minutes' LIMIT 100
        """,(rs,i) -> Map.entry(rs.getObject(1,UUID.class),rs.getString(2))).forEach(item -> remove(item.getValue(),item.getKey()));
    db.queryForList("SELECT object_key FROM research_object_cleanup WHERE remove_after<=now() LIMIT 100",String.class)
        .forEach(key -> remove(key,null));
  }

  private void expireConsents(UUID project) {
    auth.project(project,true);
    List<UUID> expired = db.query("""
        UPDATE research_consents SET status='EXPIRED' WHERE project_id=? AND status='GRANTED' AND expires_at<=now() RETURNING id
        """,(rs,i) -> rs.getObject(1,UUID.class),project);
    for (UUID id : expired) audit.record(null,project,id,"CONSENT_EXPIRED");
  }

  private void defer(String key) {
    if (key!=null) db.update("""
        INSERT INTO research_object_cleanup(object_key,remove_after) VALUES (?,now()+interval '15 minutes')
        ON CONFLICT DO NOTHING
        """,key);
  }

  private void remove(String key,UUID id) {
    try {
      if (Boolean.TRUE.equals(db.queryForObject("""
          SELECT EXISTS(SELECT 1 FROM research_datasets WHERE object_key=? AND status IN ('AVAILABLE','GENERATING'))
          """,Boolean.class,key))) return;
      storage.deleteObject(key);
      db.update("DELETE FROM research_object_cleanup WHERE object_key=?",key);
      if (id!=null) db.update("""
          UPDATE research_datasets SET purged_at=now() WHERE id=? AND object_key=? AND status IN ('INVALIDATED','FAILED','EXPIRED')
          """,id,key);
    } catch (com.healthbridge.storage.StorageUnavailable | org.springframework.dao.DataAccessException retryLater) {
      // The next retention pass retries the recorded object key.
    }
  }
}
