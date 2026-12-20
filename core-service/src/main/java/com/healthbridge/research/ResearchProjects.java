
package com.healthbridge.research;

import static com.healthbridge.research.ResearchModels.*;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.healthbridge.appointment.InAppNotifications;
import java.sql.Array;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class ResearchProjects {
  private final JdbcTemplate db;
  private final ObjectMapper json;
  private final ResearchAuthorizationService auth;
  private final ResearchAudit audit;
  private final InAppNotifications notices;

  ResearchProjects(JdbcTemplate db, ObjectMapper json, ResearchAuthorizationService auth,
      ResearchAudit audit, InAppNotifications notices) {
    this.db = db;
    this.json = json;
    this.auth = auth;
    this.audit = audit;
    this.notices = notices;
  }

  @Transactional
  Details create(UUID actor, Proposal proposal) {
    Profile profile = auth.researcher(actor);
    UUID id = UUID.randomUUID();
    db.update("INSERT INTO research_projects(id,researcher_id,status,current_version) VALUES (?,?,'DRAFT',1)", id, actor);
    insertVersion(id, 1, proposal, profile);
    audit.record(actor,id,id,"PROPOSAL_CREATED");
    return details(auth.project(id,false));
  }

  @Transactional
  Details revise(UUID actor, UUID id, Change input) {
    Project project = auth.own(actor,id,true);
    expectVersion(project,input.expectedVersion());
    if (!Set.of("DRAFT","CHANGES_REQUESTED","APPROVED","ACTIVE","REJECTED").contains(project.status()))
      throw conflict("This proposal cannot be revised in its current state.");
    if (Set.of("APPROVED","ACTIVE").contains(project.status())) invalidate(id,"INVALIDATED",actor);
    int version = project.version()+1;
    insertVersion(id,version,input.proposal(),auth.researcher(actor));
    db.update("""
        UPDATE research_projects SET status='DRAFT',current_version=?,starts_at=NULL,ends_at=NULL,updated_at=now() WHERE id=?
        """,version,id);
    audit.record(actor,id,id,"PROPOSAL_REVISED");
    return details(auth.project(id,false));
  }

  @Transactional
  Details transition(UUID actor, UUID id, int expected, String action) {
    Project project = auth.own(actor,id,true);
    expectVersion(project,expected);
    switch (action) {
      case "SUBMITTED" -> {
        if (!"DRAFT".equals(project.status())) throw conflict("Only drafts can be submitted.");
        for (UUID admin : db.query("SELECT id FROM users WHERE role='ADMIN' AND status='ACTIVE'",
            (rs,i) -> rs.getObject(1,UUID.class))) {
          notice(admin,"RESEARCH_PROPOSAL_SUBMITTED","A research proposal is ready for review.",id);
        }
      }
      case "COMPLETED" -> {
        auth.requireActive(project,actor,true);
        invalidate(id,"INVALIDATED",actor);
      }
      case "CANCELLED" -> {
        if (!Set.of("DRAFT","SUBMITTED","CHANGES_REQUESTED","APPROVED","ACTIVE").contains(project.status()))
          throw conflict("This project cannot be cancelled in its current state.");
        invalidate(id,"INVALIDATED",actor);
      }
      default -> throw new IllegalArgumentException("Invalid transition");
    }
    setStatus(id,action);
    audit.record(actor,id,id,"PROJECT_"+action);
    return details(auth.project(id,false));
  }

  @Transactional
  Details review(UUID actor, UUID id, Decision decision, ReviewInput input) {
    Project project = adminProject(actor,id,true);
    expectVersion(project,input.expectedVersion());
    if (decision == Decision.SUSPENDED) auth.requireActive(project,actor,true);
    else if (!"SUBMITTED".equals(project.status())) throw conflict("Only submitted proposals can be reviewed.");

    Version current = version(id,project.version());
    Set<Category> scope = input.categories() == null ? Set.of() : input.categories();
    if (decision == Decision.APPROVED && (scope.isEmpty() || !current.proposal().categories().containsAll(scope)
        || (input.exportAllowed() && !current.proposal().exportRequested())))
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Approve a subset of the requested scope and export permissions.");
    if (decision != Decision.APPROVED && (!scope.isEmpty() || input.exportAllowed()))
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"This review decision cannot grant data access.");
    db.update("""
        INSERT INTO research_reviews(project_id,version,administrator_id,decision,notes,approved_scope,export_allowed)
        VALUES (?,?,?,?,?,?::text[],?)
        """,id,project.version(),actor,decision.name(),input.notes().strip(),sqlScope(scope),input.exportAllowed());
    if (decision == Decision.APPROVED) {
      OffsetDateTime start = OffsetDateTime.now();
      db.update("UPDATE research_projects SET starts_at=?,ends_at=? WHERE id=?",
          start,start.plusDays(current.proposal().durationDays()),id);
    }
    if (decision == Decision.SUSPENDED) invalidate(id,"INVALIDATED",actor);
    setStatus(id,decision.name());
    audit.record(actor,id,id,"REVIEW_"+decision.name());
    String type = switch (decision) {
      case APPROVED -> "RESEARCH_PROPOSAL_APPROVED";
      case REJECTED -> "RESEARCH_PROPOSAL_REJECTED";
      case CHANGES_REQUESTED -> "RESEARCH_CHANGES_REQUESTED";
      case SUSPENDED -> "RESEARCH_PROJECT_SUSPENDED";
    };
    notice(project.owner(),type,"A research proposal decision is available.",id);
    return details(auth.project(id,false));
  }

  @Transactional(readOnly=true)
  Page<ProjectView> list(UUID actor, boolean admin, String status, String search, int page, int size) {
    if (admin) auth.role(actor,"ADMIN");
    else auth.researcher(actor);
    return paginate(db.query("""
        SELECT p.id,p.status,p.current_version,v.proposal->>'title',v.researcher_name,v.institution,v.research_domain,p.starts_at,p.ends_at
        FROM research_projects p JOIN research_project_versions v ON v.project_id=p.id AND v.version=p.current_version
        WHERE (? OR p.researcher_id=?) AND (?='' OR p.status=?)
          AND strpos(lower(concat_ws(' ',v.proposal->>'title',v.researcher_name,v.institution)),lower(?))>0
        ORDER BY p.updated_at DESC,p.id LIMIT ? OFFSET ?
        """, (rs,i) -> new ProjectView(rs.getObject(1,UUID.class),rs.getString(2),rs.getInt(3),rs.getString(4),
        new Profile(rs.getString(5),rs.getString(6),rs.getString(7)),rs.getObject(8,OffsetDateTime.class),
        rs.getObject(9,OffsetDateTime.class)),admin,actor,status,status,search.strip(),size+1,(long)page*size),page,size);
  }

  @Transactional(readOnly=true)
  Details read(UUID actor, UUID id, boolean admin) {
    return details(admin ? adminProject(actor,id,false) : auth.own(actor,id,false));
  }

  @Transactional(readOnly=true)
  Page<Version> versions(UUID actor, UUID id, boolean admin, int page, int size) {
    if (admin) adminProject(actor,id,false);
    else auth.own(actor,id,false);
    List<Integer> versions = db.queryForList("""
        SELECT version FROM research_project_versions WHERE project_id=? ORDER BY version DESC LIMIT ? OFFSET ?
        """,Integer.class,id,size+1,(long)page*size);
    return paginate(versions.stream().map(number -> version(id,number)).toList(),page,size);
  }

  Project adminProject(UUID actor, UUID id, boolean lock) {
    auth.role(actor,"ADMIN");
    Project project = auth.project(id,lock);
    if (project == null) throw auth.missing(actor,id,null,"REVIEW_ACCESS");
    return project;
  }

  Details details(Project project) {
    Version version = version(project.id(),project.version());
    return new Details(new ProjectView(project.id(),project.status(),project.version(),version.proposal().title(),
        version.researcher(),project.start(),project.end()),version);
  }

  Version version(UUID id, int number) {
    List<Review> reviews = db.query("""
        SELECT decision,notes,approved_scope,export_allowed,created_at FROM research_reviews
        WHERE project_id=? AND version=? ORDER BY created_at,id
        """,(rs,i) -> new Review(rs.getString(1),rs.getString(2),readScope(rs.getArray(3)),rs.getBoolean(4),
        rs.getObject(5,OffsetDateTime.class)),id,number);
    return db.queryForObject("""
        SELECT proposal::text,researcher_name,institution,research_domain,created_at FROM research_project_versions
        WHERE project_id=? AND version=?
        """,(rs,i) -> new Version(number,decode(rs.getString(1),Proposal.class),
        new Profile(rs.getString(2),rs.getString(3),rs.getString(4)),rs.getObject(5,OffsetDateTime.class),reviews),id,number);
  }

  Review approval(Version version) {
    return version.reviews().stream().filter(review -> "APPROVED".equals(review.decision())).findFirst()
        .orElseThrow(() -> conflict("The current proposal needs approval."));
  }

  void invalidate(UUID id, String status, UUID actor) {
    List<UUID> affected = db.query("""
        UPDATE research_datasets SET status=? WHERE project_id=? AND status IN ('AVAILABLE','GENERATING') RETURNING id
        """,(rs,i) -> rs.getObject(1,UUID.class),status,id);
    for (UUID dataset : affected) {
      db.update("""
          UPDATE research_dataset_jobs SET status='CANCELLED',finished_at=now()
          WHERE dataset_id=? AND status IN ('PENDING','RUNNING')
          """,dataset);
      audit.record(actor,id,dataset,"DATASET_INVALIDATED");
    }
    db.update("""
        UPDATE research_consent_requests SET status='EXPIRED',resolved_at=now() WHERE project_id=? AND status='PENDING'
        """,id);
  }

  @Transactional(readOnly=true)
  Map<String,Long> statistics(UUID actor) {
    auth.role(actor,"ADMIN");
    return db.query("""
        SELECT 'projects.'||status, count(*) FROM research_projects GROUP BY status
        UNION ALL SELECT 'consents.'||status,count(*) FROM research_consents GROUP BY status
        UNION ALL SELECT 'jobs.'||status,count(*) FROM research_dataset_jobs GROUP BY status
        UNION ALL SELECT 'exports.downloaded',count(*) FROM research_exports WHERE downloaded_at IS NOT NULL
        """,(rs,i) -> Map.entry(rs.getString(1),rs.getLong(2))).stream()
        .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
  }

  @Transactional(readOnly=true)
  Page<AuditEvent> activity(UUID actor, UUID id, boolean admin, int page, int size) {
    if (admin) {
      auth.role(actor,"ADMIN");
      if (id != null) adminProject(actor,id,false);
    } else auth.own(actor,id,false);
    return paginate(db.query("""
        SELECT event,outcome,occurred_at FROM research_audit WHERE (CAST(? AS uuid) IS NULL OR project_id=?)
        AND (? OR (actor_id=? AND event<>'CONSENT_REQUESTED')) ORDER BY occurred_at DESC,id LIMIT ? OFFSET ?
        """,(rs,i) -> new AuditEvent(rs.getString(1),rs.getString(2),rs.getObject(3,OffsetDateTime.class)),
        id,id,admin,actor,size+1,(long)page*size),page,size);
  }

  @Transactional(readOnly=true)
  Page<AdminAuditEvent> adminAudit(UUID actor,UUID project,int page,int size) {
    auth.role(actor,"ADMIN");
    if (project != null) adminProject(actor,project,false);
    return paginate(db.query("""
        SELECT event,outcome,occurred_at,actor_id,project_id,resource_id,correlation_id FROM research_audit
        WHERE (CAST(? AS uuid) IS NULL OR project_id=?)
        ORDER BY occurred_at DESC,id LIMIT ? OFFSET ?
        """,(rs,i) -> new AdminAuditEvent(rs.getString(1),rs.getString(2),rs.getObject(3,OffsetDateTime.class),
        rs.getObject(4,UUID.class),rs.getObject(5,UUID.class),rs.getObject(6,UUID.class),rs.getObject(7,UUID.class)),
        project,project,size+1,(long)page*size),page,size);
  }

  @Transactional(readOnly=true)
  Overview overview(UUID researcher) {
    auth.researcher(researcher);
    Map<String,Long> counts = db.query("""
        SELECT status,count(*) FROM research_projects WHERE researcher_id=? GROUP BY status
        """,(rs,i) -> Map.entry(rs.getString(1),rs.getLong(2)),researcher).stream()
        .collect(Collectors.toMap(Map.Entry::getKey,Map.Entry::getValue));
    long available = db.queryForObject("""
        SELECT count(*) FROM research_datasets d JOIN research_projects p ON p.id=d.project_id
        WHERE p.researcher_id=? AND p.status='ACTIVE' AND p.ends_at>now() AND p.current_version=d.project_version
        AND d.status='AVAILABLE' AND d.expires_at>now() AND NOT EXISTS (
          SELECT 1 FROM research_dataset_members m JOIN research_consents c ON c.id=m.consent_id
          JOIN users u ON u.id=c.patient_id
          WHERE m.dataset_id=d.id AND (c.status<>'GRANTED' OR c.expires_at<=now() OR u.status<>'ACTIVE'))
        """,Long.class,researcher);
    List<AuditEvent> recent = db.query("""
        SELECT a.event,a.outcome,a.occurred_at FROM research_audit a JOIN research_projects p ON p.id=a.project_id
        WHERE p.researcher_id=? AND a.outcome='SUCCESS' AND a.event IN (
          'PROPOSAL_CREATED','PROPOSAL_REVISED','PROJECT_SUBMITTED','REVIEW_APPROVED','REVIEW_REJECTED',
          'REVIEW_CHANGES_REQUESTED','RECRUITMENT_STARTED','DATASET_PUBLISHED','DATASET_INVALIDATED','REVIEW_SUSPENDED')
        ORDER BY a.occurred_at DESC,a.id LIMIT 8
        """,(rs,i) -> new AuditEvent(rs.getString(1),rs.getString(2),rs.getObject(3,OffsetDateTime.class)),researcher);
    return new Overview(counts,available,recent);
  }

  void setStatus(UUID id, String status) {
    db.update("UPDATE research_projects SET status=?,updated_at=now() WHERE id=?",status,id);
  }

  void notice(UUID to, String type, String message, UUID resource) {
    notices.add(to,type,"Research update",message,resource,OffsetDateTime.now());
  }

  private void insertVersion(UUID id, int number, Proposal proposal, Profile profile) {
    db.update("""
        INSERT INTO research_project_versions(project_id,version,proposal,researcher_name,institution,research_domain)
        VALUES (?,?,?::jsonb,?,?,?)
        """,id,number,encode(proposal),profile.name(),profile.institution(),profile.domain());
  }

  String encode(Object value) {
    try { return json.writeValueAsString(value); }
    catch (JsonProcessingException e) { throw new IllegalStateException("Cannot encode research metadata",e); }
  }

  <T> T decode(String value, Class<T> type) {
    try { return json.readValue(value,type); }
    catch (JsonProcessingException e) { throw new IllegalStateException("Cannot read research metadata",e); }
  }

  static String sqlScope(Set<Category> categories) {
    return categories.stream().sorted().map(Enum::name).collect(Collectors.joining(",","{","}"));
  }

  static Set<Category> readScope(Array array) throws SQLException {
    Set<Category> categories = EnumSet.noneOf(Category.class);
    Arrays.stream((String[])array.getArray()).map(Category::valueOf).forEach(categories::add);
    return categories;
  }

  static <T> Page<T> paginate(List<T> items,int page,int size) {
    return new Page<>(items.subList(0,Math.min(items.size(),size)),page,items.size()>size);
  }

  static void expectVersion(Project project,int expected) {
    if (project.version() != expected) throw conflict("This proposal changed. Refresh the page and try again.");
  }

  static ResponseStatusException conflict(String reason) { return new ResponseStatusException(HttpStatus.CONFLICT,reason); }
}
