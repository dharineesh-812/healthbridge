
package com.healthbridge.research;

import static com.healthbridge.research.ResearchModels.*;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
@Profile("dev & !split-core")
@Order(350)
@ConditionalOnProperty(name="HEALTHBRIDGE_RESEARCH_DEV_SEED",havingValue="true")
class DevelopmentResearch implements ApplicationRunner {
  private final JdbcTemplate db;
  private final TransactionTemplate tx;
  private final BCryptPasswordEncoder passwords;
  private final String password;
  private final ResearchProjects projects;
  private final ResearchConsent consents;
  private final ResearchDatasets datasets;
  private final ResearchDatasetWorker worker;
  private final ResearchAudit audit;

  DevelopmentResearch(JdbcTemplate db,TransactionTemplate tx,BCryptPasswordEncoder passwords,
      @Value("${HEALTHBRIDGE_RESEARCH_DEMO_PASSWORD:}") String password,ResearchProjects projects,
      ResearchConsent consents,ResearchDatasets datasets,ResearchDatasetWorker worker,ResearchAudit audit) {
    this.db = db;
    this.tx = tx;
    this.passwords = passwords;
    this.password = password;
    this.projects = projects;
    this.consents = consents;
    this.datasets = datasets;
    this.worker = worker;
    this.audit = audit;
  }

  @Override
  public void run(ApplicationArguments args) {
    if (password.length()<14 || password.getBytes(StandardCharsets.UTF_8).length>72)
      throw new IllegalStateException("Set HEALTHBRIDGE_RESEARCH_DEMO_PASSWORD to a unique development password of 14–72 bytes.");
    String hash = passwords.encode(password);
    tx.executeWithoutResult(status -> accounts(hash));
    UUID researcher = fixture("researcher-0");
    List<UUID> admins = db.query("SELECT id FROM users WHERE role='ADMIN' AND status='ACTIVE' ORDER BY id LIMIT 1",
        (rs,i) -> rs.getObject(1,UUID.class));
    ensure(researcher,"Synthetic draft proposal",null,null);
    ensure(researcher,"Synthetic proposal awaiting review",null,"SUBMITTED");
    if (admins.isEmpty()) return;
    UUID admin = admins.getFirst();
    ensure(researcher,"Synthetic approved proposal",admin,"APPROVED");
    ensure(researcher,"Synthetic rejected proposal",admin,"REJECTED");
    ensure(researcher,"Synthetic suspended proposal",admin,"SUSPENDED");
    sampleRelease(researcher,admin,"Synthetic age-group participation",false);
    sampleRelease(researcher,admin,"Synthetic withdrawal demonstration",true);
    expiredExample(researcher);
  }

  private void accounts(String hash) {
    for (int i=0;i<5;i++) {
      UUID id = fixture("researcher-"+i);
      account(id,i==0 ? "research-demo@example.test" : "research-demo-"+i+"@example.test",hash,"RESEARCHER");
      db.update("""
          INSERT INTO researcher_profiles(user_id,full_name,institution,research_domain,verification_status)
          VALUES (?,?,?,'Health systems','APPROVED') ON CONFLICT (user_id) DO NOTHING
          """,id,"Fictional Researcher "+(i+1),"Example Research Institute "+(i+1));
    }
    for (int i=1;i<=120;i++) {
      UUID id = fixture("patient-"+i);
      account(id,email(i),hash,"PATIENT");
      int[] ages = {24,37,53,67};
      db.update("""
          INSERT INTO patient_profiles(user_id,full_name,date_of_birth) VALUES (?,?,?) ON CONFLICT (user_id) DO NOTHING
          """,id,"Synthetic Participant "+i,LocalDate.now().minusYears(ages[(i-1)/30]).minusMonths(2));
      db.update("""
          INSERT INTO research_synthetic_participants(patient_id,region) VALUES (?,?) ON CONFLICT (patient_id) DO NOTHING
          """,id,Region.values()[(i-1)/24].name());
    }
  }

  private void account(UUID id,String email,String hash,String role) {
    db.update("""
        INSERT INTO users(id,email,password_hash,role,status) VALUES (?,?,?,?,'ACTIVE') ON CONFLICT (id) DO NOTHING
        """,id,email,hash,role);
  }

  private UUID ensure(UUID researcher,String title,UUID admin,String state) {
    List<UUID> existing = db.query("""
        SELECT p.id FROM research_projects p JOIN research_project_versions v ON v.project_id=p.id AND v.version=1
        WHERE p.researcher_id=? AND v.proposal->>'title'=? LIMIT 1
        """,(rs,i) -> rs.getObject(1,UUID.class),researcher,title);
    if (!existing.isEmpty()) return null;
    Proposal proposal = new Proposal(title,"Synthetic educational demonstration of consent-governed aggregates.",
        "Explore count bands across age groups.","Demonstrate voluntary research participation and aggregate release.",
        "Age-group distribution bands.","Fixed aggregate dimensions and minimum cohort controls.",
        Set.of(Category.AGE_GROUP),new Criteria(18,29,null),30,14,true);
    UUID id = projects.create(researcher,proposal).project().id();
    if (state == null) return id;
    projects.transition(researcher,id,1,"SUBMITTED");
    if (admin == null) return id;
    if ("REJECTED".equals(state)) {
      projects.review(admin,id,Decision.REJECTED,new ReviewInput(1,"Fictional decision for demonstration.",Set.of(),false));
    } else {
      projects.review(admin,id,Decision.APPROVED,new ReviewInput(1,"Synthetic data and aggregate CSV reviewed.",Set.of(Category.AGE_GROUP),true));
      if ("SUSPENDED".equals(state)) projects.review(admin,id,Decision.SUSPENDED,
          new ReviewInput(1,"Fictional suspension for demonstration.",Set.of(),false));
    }
    return id;
  }

  private void sampleRelease(UUID researcher,UUID admin,String title,boolean withdraw) {
    UUID id = ensure(researcher,title,admin,"APPROVED");
    if (id == null) {
      id = db.queryForObject("""
          SELECT p.id FROM research_projects p JOIN research_project_versions v ON v.project_id=p.id AND v.version=1
          WHERE p.researcher_id=? AND v.proposal->>'title'=? LIMIT 1
          """,UUID.class,researcher,title);
      var project = projects.read(researcher,id,false).project();
      if (project.version()!=1 || !Set.of("ACTIVE","APPROVED").contains(project.status())
          || project.end()==null || !project.end().isAfter(java.time.OffsetDateTime.now())) return;
      if (Boolean.TRUE.equals(db.queryForObject("""
          SELECT EXISTS (SELECT 1 FROM research_datasets WHERE project_id=? AND status IN ('AVAILABLE','INVALIDATED','EXPIRED'))
          """,Boolean.class,id))) return;
    }
    consents.recruit(researcher,id);
    for (int i=1;i<=14;i++) {
      UUID patient = fixture("patient-"+i);
      UUID request = db.queryForObject("SELECT id FROM research_consent_requests WHERE project_id=? AND patient_id=?",UUID.class,id,patient);
      if ("PENDING".equals(consents.get(patient,request,false).status()))
        consents.decide(patient,request,i==14 ? null : new Grant(true,Set.of(Category.AGE_GROUP),true));
    }
    Job job = datasets.generate(researcher,id,Set.of(Category.AGE_GROUP));
    worker.process(job.dataset().id());
    if (withdraw && "AVAILABLE".equals(datasets.get(job.dataset().id()).status())) {
      List<Member> active = db.query("""
          SELECT id,patient_id,expires_at FROM research_consents WHERE project_id=? AND status='GRANTED'
          ORDER BY decided_at,id LIMIT 1
          """,(rs,i) -> new Member(rs.getObject(1,UUID.class),rs.getObject(2,UUID.class),
          rs.getObject(3,java.time.OffsetDateTime.class)),id);
      if (!active.isEmpty()) consents.withdraw(active.getFirst().patient(),active.getFirst().consent());
    }
  }

  private void expiredExample(UUID researcher) {
    UUID patient = fixture("patient-15");
    List<UUID> invitations = db.query("""
        SELECT r.id FROM research_consent_requests r JOIN research_projects p ON p.id=r.project_id
        JOIN research_project_versions v ON v.project_id=p.id AND v.version=r.version
        WHERE p.researcher_id=? AND p.current_version=1 AND r.version=1 AND r.patient_id=?
        AND p.status='ACTIVE' AND p.ends_at>now() AND r.status='PENDING' AND r.expires_at>now()
        AND v.proposal->>'title'='Synthetic age-group participation'
        """,(rs,i) -> rs.getObject(1,UUID.class),researcher,patient);
    for (UUID invitation : invitations) tx.executeWithoutResult(status -> {
      Participation receipt = consents.decide(patient,invitation,new Grant(true,Set.of(Category.AGE_GROUP),true));
      db.update("UPDATE research_consents SET status='EXPIRED',expires_at=now()-interval '1 day' WHERE id=?",receipt.id());
      audit.record(null,receipt.projectId(),receipt.id(),"CONSENT_EXPIRED");
    });
  }

  static String email(int n) { return "research-patient-%03d@example.test".formatted(n); }

  private static UUID fixture(String key) {
    return UUID.nameUUIDFromBytes(("healthbridge-research-demo:"+key).getBytes(StandardCharsets.UTF_8));
  }
}
