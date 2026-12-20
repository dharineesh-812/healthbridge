
package com.healthbridge.research;

import static com.healthbridge.research.ResearchModels.*;
import static com.healthbridge.research.ResearchProjects.*;
import com.healthbridge.appointment.InAppNotifications;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class ResearchConsent {
  private static final String PARTICIPATION = """
      SELECT r.id,r.project_id,r.version,r.status,v.proposal->>'title',v.proposal->>'purpose',
        v.researcher_name,v.institution,v.research_domain,a.approved_scope,a.export_allowed,
        (v.proposal->>'retentionDays')::int,a.created_at+make_interval(days=>(v.proposal->>'durationDays')::int),
        r.expires_at,r.resolved_at,NULL::timestamptz
      FROM research_consent_requests r
      JOIN research_project_versions v ON v.project_id=r.project_id AND v.version=r.version
      JOIN research_reviews a ON a.project_id=r.project_id AND a.version=r.version AND a.decision='APPROVED'
      """;
  private static final String CONSENTS = """
      SELECT c.id,c.project_id,c.version,
        CASE WHEN c.status='GRANTED' AND (c.expires_at<=now() OR p.current_version<>c.version
           OR p.status NOT IN ('ACTIVE','APPROVED') OR p.ends_at<=now()) THEN 'EXPIRED' ELSE c.status END,
        v.proposal->>'title',v.proposal->>'purpose',v.researcher_name,v.institution,v.research_domain,
        c.scope,c.export_allowed,(v.proposal->>'retentionDays')::int,
        a.created_at+make_interval(days=>(v.proposal->>'durationDays')::int),c.expires_at,c.decided_at,c.withdrawn_at
      FROM research_consents c JOIN research_projects p ON p.id=c.project_id
      JOIN research_project_versions v ON v.project_id=c.project_id AND v.version=c.version
      JOIN research_reviews a ON a.project_id=c.project_id AND a.version=c.version AND a.decision='APPROVED'
      """;
  private final JdbcTemplate db;
  private final ResearchAuthorizationService auth;
  private final ResearchProjects projects;
  private final ResearchCohort cohort;
  private final ResearchPrivacyService privacy;
  private final ResearchAudit audit;
  private final InAppNotifications notices;
  private final int requestDays;
  private final int recruitmentLimit;

  ResearchConsent(JdbcTemplate db, ResearchAuthorizationService auth, ResearchProjects projects, ResearchCohort cohort,
      ResearchPrivacyService privacy, ResearchAudit audit, InAppNotifications notices,
      @Value("${healthbridge.research.request-days:14}") int requestDays,
      @Value("${healthbridge.research.recruitment-limit:250}") int recruitmentLimit) {
    this.db = db;
    this.auth = auth;
    this.projects = projects;
    this.cohort = cohort;
    this.privacy = privacy;
    this.audit = audit;
    this.notices = notices;
    this.requestDays = Math.max(1,Math.min(requestDays,30));
    this.recruitmentLimit = Math.max(1,Math.min(recruitmentLimit,1000));
  }

  @Transactional
  Summary recruit(UUID actor, UUID id) {
    Project project = auth.own(actor,id,true);
    auth.requireActive(project,actor,true);
    List<Candidate> candidates = candidates(project);
    if ("APPROVED".equals(project.status())) {
      OffsetDateTime now = OffsetDateTime.now();
      OffsetDateTime expires = earlier(now.plusDays(requestDays),project.end());
      for (Candidate candidate : candidates.stream().limit(recruitmentLimit).toList()) {
        UUID request = UUID.randomUUID();
        db.update("""
            INSERT INTO research_consent_requests(id,project_id,version,patient_id,status,expires_at)
            VALUES (?,?,?,?,'PENDING',?)
            """,request,id,project.version(),candidate.id(),expires);
        notices.add(candidate.id(),"RESEARCH_CONSENT_REQUESTED","Research invitation",
            "A voluntary research participation request is available.",request,now);
        audit.record(actor,id,request,"CONSENT_REQUESTED");
      }
      projects.setStatus(id,"ACTIVE");
      audit.record(actor,id,id,"RECRUITMENT_STARTED");
    }
    return summarize(project,candidates.size());
  }

  @Transactional(readOnly=true)
  Summary summary(UUID actor, UUID id, boolean admin) {
    Project project = admin ? projects.adminProject(actor,id,false) : auth.own(actor,id,false);
    if (!admin) auth.requireActive(project,actor,true);
    int eligible = project.start() == null ? 0 : candidates(project).size();
    return summarize(project,eligible);
  }

  List<Candidate> candidates(Project project) {
    return cohort.eligible(project,projects.version(project.id(),project.version()).proposal().criteria());
  }

  private Summary summarize(Project project, int eligible) {
    UUID id = project.id();
    int version = project.version();
    Long invited = db.queryForObject("SELECT count(*) FROM research_consent_requests WHERE project_id=? AND version=?",
        Long.class,id,version);
    Long active = db.queryForObject("""
        SELECT count(*) FROM research_consents WHERE project_id=? AND version=? AND status='GRANTED' AND expires_at>now()
        """,Long.class,id,version);
    boolean open = project.end() != null && project.end().isAfter(OffsetDateTime.now())
        && Set.of("ACTIVE","APPROVED").contains(project.status());
    return new Summary(privacy.band(eligible),privacy.band(invited),privacy.band(open ? active : 0));
  }

  @Transactional(readOnly=true)
  Page<Participation> list(UUID patient,boolean consents,String status,int page,int size) {
    auth.role(patient,"PATIENT");
    String select = consents ? CONSENTS + """
        WHERE c.patient_id=? AND (?='' OR (c.status=? AND (c.status<>'GRANTED'
          OR (c.expires_at>now() AND p.current_version=c.version AND p.status IN ('ACTIVE','APPROVED') AND p.ends_at>now()))))
        ORDER BY c.decided_at DESC,c.id
        """ :
        PARTICIPATION + " WHERE r.patient_id=? AND (?='' OR (r.status=? AND r.expires_at>now())) ORDER BY r.requested_at DESC,r.id";
    return paginate(db.query(select + " LIMIT ? OFFSET ?",ResearchConsent::map,patient,status,status,size+1,(long)page*size),
        page,size);
  }

  @Transactional(readOnly=true)
  Participation get(UUID patient,UUID id,boolean consent) {
    auth.role(patient,"PATIENT");
    return owned(patient,id,consent);
  }

  @Transactional
  Participation decide(UUID patient, UUID id, Grant grant) {
    auth.role(patient,"PATIENT");
    Participation initial = owned(patient,id,false);
    Project project = auth.project(initial.projectId(),true);
    auth.requireActive(project,patient,false);
    Participation request = owned(patient,id,false);
    if (project.version() != request.version() || !"PENDING".equals(request.status())
        || !request.expiresAt().isAfter(OffsetDateTime.now())
        || candidates(project).stream().noneMatch(candidate -> candidate.id().equals(patient)))
      throw auth.forbid(patient,project.id(),id,"CONSENT_DECISION");
    boolean granting = grant != null;
    Set<Category> scope = granting ? grant.categories() : Set.of();
    boolean export = granting && grant.exportAllowed();
    if (granting && (!grant.confirmed() || scope.isEmpty() || !request.categories().containsAll(scope)
        || export && !request.exportAllowed())) throw conflict("Consent must be explicit and stay within the approved scope.");
    String status = granting ? "GRANTED" : "DECLINED";
    UUID consent = UUID.randomUUID();
    int resolved = db.update("""
        UPDATE research_consent_requests SET status=?,resolved_at=now() WHERE id=? AND status='PENDING' AND expires_at>clock_timestamp()
        """,status,id);
    if (resolved == 0) throw auth.forbid(patient,project.id(),id,"CONSENT_DECISION");
    db.update("""
        INSERT INTO research_consents(id,request_id,project_id,version,patient_id,status,scope,notice_version,export_allowed,expires_at)
        VALUES (?,?,?,?,?,?,?::text[],1,?,?)
        """,consent,id,project.id(),project.version(),patient,status,sqlScope(scope),export,project.end());
    audit.record(patient,project.id(),consent,"CONSENT_"+status);
    return owned(patient,consent,true);
  }

  @Transactional
  Participation withdraw(UUID patient,UUID id) {
    auth.role(patient,"PATIENT");
    Participation prior = owned(patient,id,true);
    Project project = auth.project(prior.projectId(),true);
    int changed = db.update("""
        UPDATE research_consents SET status='WITHDRAWN',withdrawn_at=now()
        WHERE id=? AND patient_id=? AND status='GRANTED' AND expires_at>now()
        """,id,patient);
    if (changed == 0) {
      if ("WITHDRAWN".equals(prior.status())) return prior;
      throw conflict("This consent is no longer active.");
    }
    List<UUID> affected = db.query("""
        UPDATE research_datasets d SET status='INVALIDATED' WHERE status='AVAILABLE'
        AND EXISTS(SELECT 1 FROM research_dataset_members m WHERE m.dataset_id=d.id AND m.consent_id=?)
        RETURNING d.id
        """,(rs,i) -> rs.getObject(1,UUID.class),id);
    audit.record(patient,project.id(),id,"CONSENT_WITHDRAWN");
    for (UUID dataset : affected) audit.record(null,project.id(),dataset,"DATASET_INVALIDATED");
    if (!affected.isEmpty()) projects.notice(project.owner(),"RESEARCH_DATASET_INVALIDATED",
        "A dataset is no longer available. Review the dataset activity.",project.id());
    return owned(patient,id,true);
  }

  @Transactional(readOnly=true)
  Page<AuditEvent> history(UUID patient,UUID id,int page,int size) {
    auth.role(patient,"PATIENT");
    owned(patient,id,true);
    return paginate(db.query("""
        SELECT event,outcome,occurred_at FROM research_audit a WHERE
        (a.resource_id=? AND a.event IN ('CONSENT_GRANTED','CONSENT_DECLINED','CONSENT_WITHDRAWN','CONSENT_EXPIRED'))
        OR (a.event IN ('DATASET_EXPORTED','DATASET_VIEWED','DATASET_PUBLISHED','DATASET_INVALIDATED')
            AND EXISTS(SELECT 1 FROM research_dataset_members m WHERE m.dataset_id=a.resource_id AND m.consent_id=?))
        ORDER BY occurred_at DESC,id LIMIT ? OFFSET ?
        """,(rs,i) -> new AuditEvent(rs.getString(1),rs.getString(2),rs.getObject(3,OffsetDateTime.class)),
        id,id,size+1,(long)page*size),page,size);
  }

  private Participation owned(UUID patient,UUID id,boolean consent) {
    String where = consent ? " WHERE c.id=? AND c.patient_id=?" : " WHERE r.id=? AND r.patient_id=?";
    return db.query((consent ? CONSENTS : PARTICIPATION) + where,ResearchConsent::map,id,patient).stream()
        .findFirst().orElseThrow(() -> auth.missing(patient,null,id,"CONSENT_ACCESS"));
  }

  private static Participation map(ResultSet rs,int row) throws SQLException {
    String status = rs.getString(4);
    OffsetDateTime expires = rs.getObject(14,OffsetDateTime.class);
    if ("PENDING".equals(status) && !expires.isAfter(OffsetDateTime.now())) status = "EXPIRED";
    return new Participation(rs.getObject(1,UUID.class),rs.getObject(2,UUID.class),rs.getInt(3),status,
        rs.getString(5),rs.getString(6),new Profile(rs.getString(7),rs.getString(8),rs.getString(9)),
        readScope(rs.getArray(10)),rs.getBoolean(11),rs.getInt(12),rs.getObject(13,OffsetDateTime.class),
        expires,rs.getObject(15,OffsetDateTime.class),rs.getObject(16,OffsetDateTime.class));
  }

  static OffsetDateTime earlier(OffsetDateTime a,OffsetDateTime b) { return a.isBefore(b) ? a : b; }
}
