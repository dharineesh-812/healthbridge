
package com.healthbridge.research;

import static com.healthbridge.research.ResearchModels.*;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
class ResearchAuthorizationService {
  private final JdbcTemplate db;
  private final ResearchAudit audit;

  ResearchAuthorizationService(JdbcTemplate db, ResearchAudit audit) {
    this.db = db;
    this.audit = audit;
  }

  Profile researcher(UUID actor) {
    return db.query("""
        SELECT r.full_name,r.institution,r.research_domain FROM researcher_profiles r JOIN users u ON u.id=r.user_id
        WHERE r.user_id=? AND u.role='RESEARCHER' AND u.status='ACTIVE' AND r.verification_status='APPROVED'
        """, (rs,i) -> new Profile(rs.getString(1), rs.getString(2), rs.getString(3)), actor)
        .stream().findFirst().orElseThrow(() -> forbid(actor, null, null, "RESEARCHER_VERIFICATION"));
  }

  void role(UUID actor, String role) {
    if (!Boolean.TRUE.equals(db.queryForObject("SELECT EXISTS(SELECT 1 FROM users WHERE id=? AND role=? AND status='ACTIVE')",
        Boolean.class, actor, role))) throw forbid(actor, null, null, "ROLE_CHECK");
  }

  Project project(UUID id, boolean lock) {
    String sql = """
        SELECT id,researcher_id,status,current_version,starts_at,ends_at FROM research_projects WHERE id=?
        """;
    return db.query(lock ? sql + " FOR UPDATE" : sql, (rs,i) -> new Project(rs.getObject(1, UUID.class),
        rs.getObject(2, UUID.class), rs.getString(3), rs.getInt(4), rs.getObject(5, OffsetDateTime.class),
        rs.getObject(6, OffsetDateTime.class)), id).stream().findFirst().orElse(null);
  }

  Project own(UUID actor, UUID id, boolean lock) {
    researcher(actor);
    Project project = project(id, lock);
    if (project == null || !project.owner().equals(actor)) throw missing(actor, id, null, "PROJECT_ACCESS");
    return project;
  }

  void requireActive(Project project, UUID actor, boolean allowApproved) {
    if (project.end() == null || !project.end().isAfter(OffsetDateTime.now())
        || !("ACTIVE".equals(project.status()) || allowApproved && "APPROVED".equals(project.status()))) {
      throw forbid(actor, project.id(), null, "PROJECT_SCOPE");
    }
  }

  ResponseStatusException forbid(UUID actor, UUID project, UUID resource, String action) {
    audit.denied(actor, project, resource, action);
    return new ResponseStatusException(HttpStatus.FORBIDDEN, "This research action is unavailable.");
  }

  ResponseStatusException missing(UUID actor, UUID project, UUID resource, String action) {
    audit.denied(actor, project, resource, action);
    return new ResponseStatusException(HttpStatus.NOT_FOUND, "Research resource unavailable.");
  }
}
