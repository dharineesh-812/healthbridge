
package com.healthbridge.research;

import static com.healthbridge.research.ResearchModels.*;
import static com.healthbridge.research.ResearchProjects.*;
import com.healthbridge.storage.ObjectStorageService;
import com.healthbridge.infrastructure.messaging.DomainEvents;
import java.io.IOException;
import java.io.InputStream;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class ResearchDatasets {
  private static final String COLUMNS = "d.id,d.project_id,d.project_version,d.dataset_version,d.status,d.scope,d.export_allowed,d.generated_at,d.expires_at";
  private final JdbcTemplate db;
  private final ResearchAuthorizationService auth;
  private final ResearchProjects projects;
  private final ResearchAudit audit;
  private final ObjectStorageService storage;
  private final ResearchPrivacyService privacy;
  private final int exportLimit;
  private final DomainEvents events;

  ResearchDatasets(JdbcTemplate db, ResearchAuthorizationService auth, ResearchProjects projects, ResearchAudit audit,
      ObjectStorageService storage, ResearchPrivacyService privacy,DomainEvents events,
      @Value("${healthbridge.research.export-limit:20}") int exportLimit) {
    this.db = db;
    this.auth = auth;
    this.projects = projects;
    this.audit = audit;
    this.storage = storage;
    this.privacy = privacy;
    this.exportLimit = Math.max(1,Math.min(exportLimit,100));
    this.events=events;
  }

  @Transactional
  Job generate(UUID actor, UUID id, Set<Category> requested) {
    Project project = auth.own(actor,id,true);
    auth.requireActive(project,actor,false);
    Review approval = projects.approval(projects.version(id,project.version()));
    if (requested != null && !requested.isEmpty() && !approval.categories().equals(requested))
      throw auth.forbid(actor,id,null,"DATASET_SCOPE");
    List<UUID> existing = db.query("""
        SELECT id FROM research_datasets WHERE project_id=? AND project_version=?
        AND (status='GENERATING' OR (status='AVAILABLE' AND expires_at>now())) ORDER BY dataset_version DESC LIMIT 1
        """,(rs,i) -> rs.getObject(1,UUID.class),id,project.version());
    if (!existing.isEmpty()) return job(existing.getFirst());
    UUID dataset = UUID.randomUUID();
    Integer number = db.queryForObject("SELECT coalesce(max(dataset_version),0)+1 FROM research_datasets WHERE project_id=?",
        Integer.class,id);
    db.update("""
        INSERT INTO research_datasets(id,project_id,project_version,dataset_version,status,scope,export_allowed,object_key)
        VALUES (?,?,?,?,'GENERATING',?::text[],?,?)
        """,dataset,id,project.version(),number,sqlScope(approval.categories()),approval.exportAllowed(),key(dataset));
    db.update("INSERT INTO research_dataset_jobs(dataset_id,status) VALUES (?,'PENDING')",dataset);
    queue(dataset,project.version());
    audit.record(actor,id,dataset,"DATASET_REQUESTED");
    return job(dataset);
  }

  @Transactional(readOnly=true)
  Page<Dataset> list(UUID actor,UUID project,boolean admin,int page,int size) {
    if (admin) projects.adminProject(actor,project,false);
    else auth.own(actor,project,false);
    return paginate(db.query("SELECT " + COLUMNS + " " + """
        FROM research_datasets d WHERE d.project_id=? ORDER BY d.dataset_version DESC LIMIT ? OFFSET ?
        """,ResearchDatasets::map,project,size+1,(long)page*size),page,size);
  }

  @Transactional(readOnly=true)
  Job readJob(UUID actor, UUID dataset) {
    Dataset data = existing(actor,dataset);
    auth.own(actor,data.projectId(),false);
    return job(dataset);
  }

  @Transactional(readOnly=true)
  Dataset metadata(UUID actor,UUID dataset) {
    Dataset data = existing(actor,dataset);
    auth.own(actor,data.projectId(),false);
    return data;
  }

  Snapshot load(UUID id) {
    String object=db.queryForObject("SELECT object_key FROM research_datasets WHERE id=?",String.class,id);
    try (InputStream input = storage.downloadObject(object)) {
      byte[] bytes = input.readNBytes(262145);
      if (bytes.length > 262144) throw new IOException("Research aggregate too large");
      String expected = db.queryForObject("SELECT checksum FROM research_datasets WHERE id=?",String.class,id);
      if (!checksum(bytes).equals(expected)) throw new IOException("Research object checksum mismatch");
      return projects.decode(new String(bytes,java.nio.charset.StandardCharsets.UTF_8),Snapshot.class);
    } catch (IOException | IllegalStateException | com.healthbridge.storage.StorageUnavailable failure) {
      throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"The research dataset is temporarily unavailable.");
    }
  }

  @Transactional
  Dataset authorize(UUID actor, UUID id, boolean export) {
    Dataset before = existing(actor,id);
    Project project = auth.own(actor,before.projectId(),true);
    auth.requireActive(project,actor,false);
    Dataset data = existing(actor,id);
    if (project.version() != data.projectVersion() || !"AVAILABLE".equals(data.status())
        || data.expiresAt() == null || !data.expiresAt().isAfter(OffsetDateTime.now()) || !validMembers(id)
        || export && !data.exportAllowed()) throw auth.forbid(actor,project.id(),id,export ? "DATASET_EXPORT" : "DATASET_VIEW");
    return data;
  }

  @Transactional
  Snapshot recordView(UUID actor,UUID id, Snapshot snapshot, Category category) {
    Dataset data = authorize(actor,id,false);
    if (category != null && !data.categories().contains(category))
      throw auth.forbid(actor,data.projectId(),id,"ANALYTICS_SCOPE");
    audit.record(actor,data.projectId(),id,"DATASET_VIEWED");
    return category == null ? snapshot : new Snapshot(snapshot.disclosure(),snapshot.participantBand(),
        snapshot.charts().stream().filter(chart -> chart.category() == category).toList());
  }

  @Transactional
  Export requestExport(UUID actor,UUID id) {
    Dataset data = authorize(actor,id,true);
    // The researcher row serializes the rate limit across projects.
    db.queryForObject("SELECT id FROM users WHERE id=? FOR UPDATE",UUID.class,actor);
    Long recent = db.queryForObject("""
        SELECT count(*) FROM research_exports WHERE researcher_id=? AND requested_at>now()-interval '24 hours'
        """,Long.class,actor);
    if (recent >= exportLimit) throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,"Daily research export limit reached.");
    UUID export = UUID.randomUUID();
    db.update("INSERT INTO research_exports(id,dataset_id,researcher_id) VALUES (?,?,?)",export,id,actor);
    audit.record(actor,data.projectId(),id,"EXPORT_REQUESTED");
    return new Export(export,"CSV");
  }

  @Transactional
  UUID authorizeExport(UUID actor,UUID id,boolean recordTransfer) {
    UUID dataset = db.query("""
        SELECT dataset_id FROM research_exports WHERE id=? AND researcher_id=? AND requested_at>now()-interval '1 day'
        """,(rs,i) -> rs.getObject(1,UUID.class),id,actor).stream().findFirst()
        .orElseThrow(() -> auth.missing(actor,null,id,"EXPORT_ACCESS"));
    Dataset data = authorize(actor,dataset,true);
    if (recordTransfer) {
      int changed = db.update("UPDATE research_exports SET downloaded_at=now() WHERE id=? AND downloaded_at IS NULL",id);
      if (changed == 0) throw auth.forbid(actor,data.projectId(),data.id(),"EXPORT_ALREADY_USED");
      audit.record(actor,data.projectId(),data.id(),"DATASET_EXPORTED");
    }
    return dataset;
  }

  byte[] csv(Snapshot data) { return privacy.csv(data); }

  boolean validMembers(UUID dataset) {
    return Boolean.TRUE.equals(db.queryForObject("""
        SELECT NOT EXISTS (
          SELECT 1 FROM research_dataset_members m JOIN research_consents c ON c.id=m.consent_id
          JOIN users u ON u.id=c.patient_id
          WHERE m.dataset_id=? AND (c.status<>'GRANTED' OR c.expires_at<=now() OR u.status<>'ACTIVE')
        )
        """,Boolean.class,dataset));
  }

  Dataset get(UUID id) {
    return db.query("SELECT " + COLUMNS + " FROM research_datasets d WHERE d.id=?",ResearchDatasets::map,id)
        .stream().findFirst().orElse(null);
  }

  private Dataset existing(UUID actor,UUID id) {
    Dataset data = get(id);
    if (data == null) throw auth.missing(actor,null,id,"DATASET_ACCESS");
    return data;
  }

  Job job(UUID id) {
    Dataset dataset = get(id);
    return db.queryForObject("SELECT status,failure_code FROM research_dataset_jobs WHERE dataset_id=?",
        (rs,i) -> new Job(dataset,rs.getString(1),rs.getString(2)),id);
  }

  static String key(UUID id) { return "research/" + id + ".json"; }

  void queue(UUID id,int projectVersion) {
    events.enqueue("ResearchDatasetGenerationRequested","dataset",id,(long)projectVersion,"research.dataset.requested",0);
  }

  static String checksum(byte[] bytes) {
    try { return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes)); }
    catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
  }

  private static Dataset map(ResultSet rs,int row) throws SQLException {
    OffsetDateTime expires = rs.getObject(9,OffsetDateTime.class);
    String status = rs.getString(5);
    if ("AVAILABLE".equals(status) && !expires.isAfter(OffsetDateTime.now())) status = "EXPIRED";
    return new Dataset(rs.getObject(1,UUID.class),rs.getObject(2,UUID.class),rs.getInt(3),rs.getInt(4),status,
        readScope(rs.getArray(6)),rs.getBoolean(7),rs.getObject(8,OffsetDateTime.class),expires);
  }
}
