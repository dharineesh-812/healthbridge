
package com.healthbridge.research;

import static com.healthbridge.research.ResearchModels.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import java.security.Principal;
import java.util.UUID;
import java.util.Map;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
class ResearchApi {
  private final ResearchProjects projects;
  private final ResearchConsent consent;
  private final ResearchDatasets datasets;

  ResearchApi(ResearchProjects projects,ResearchConsent consent,ResearchDatasets datasets) {
    this.projects = projects;
    this.consent = consent;
    this.datasets = datasets;
  }

  @PostMapping("/research/projects")
  @ResponseStatus(HttpStatus.CREATED)
  Details create(Principal actor,@Valid @RequestBody Proposal input) { return projects.create(user(actor),input); }

  @GetMapping("/research/projects/me")
  Page<ProjectView> list(Principal actor,@RequestParam(defaultValue="") @Size(max=24) String status,
      @RequestParam(defaultValue="") @Size(max=120) String search,
      @RequestParam(defaultValue="0") @Min(0) int page,@RequestParam(defaultValue="20") @Min(1) @Max(50) int size) {
    return projects.list(user(actor),false,status,search,page,size);
  }

  @GetMapping("/research/overview")
  Overview overview(Principal actor) { return projects.overview(user(actor)); }

  @GetMapping("/research/projects/{id}")
  Details project(Principal actor,@PathVariable UUID id) { return projects.read(user(actor),id,false); }

  @PutMapping("/research/projects/{id}")
  Details revise(Principal actor,@PathVariable UUID id,@Valid @RequestBody Change input) {
    return projects.revise(user(actor),id,input);
  }

  @PostMapping("/research/projects/{id}/submit")
  Details submit(Principal actor,@PathVariable UUID id,@Valid @RequestBody VersionAction input) {
    return projects.transition(user(actor),id,input.expectedVersion(),"SUBMITTED");
  }

  @PostMapping("/research/projects/{id}/complete")
  Details complete(Principal actor,@PathVariable UUID id,@Valid @RequestBody VersionAction input) {
    return projects.transition(user(actor),id,input.expectedVersion(),"COMPLETED");
  }

  @PostMapping("/research/projects/{id}/cancel")
  Details cancel(Principal actor,@PathVariable UUID id,@Valid @RequestBody VersionAction input) {
    return projects.transition(user(actor),id,input.expectedVersion(),"CANCELLED");
  }

  @GetMapping("/research/projects/{id}/versions")
  Page<Version> versions(Principal actor,@PathVariable UUID id,
      @RequestParam(defaultValue="0") @Min(0) int page,@RequestParam(defaultValue="20") @Min(1) @Max(50) int size) {
    return projects.versions(user(actor),id,false,page,size);
  }

  @GetMapping("/research/projects/{id}/activity")
  Page<AuditEvent> activity(Principal actor,@PathVariable UUID id,
      @RequestParam(defaultValue="0") @Min(0) int page,@RequestParam(defaultValue="20") @Min(1) @Max(50) int size) {
    return projects.activity(user(actor),id,false,page,size);
  }

  @PostMapping("/research/projects/{id}/cohort/preview")
  Summary preview(Principal actor,@PathVariable UUID id) { return consent.summary(user(actor),id,false); }

  @PostMapping("/research/projects/{id}/recruitment/start")
  Summary recruit(Principal actor,@PathVariable UUID id) { return consent.recruit(user(actor),id); }

  @GetMapping("/research/projects/{id}/participation-summary")
  Summary summary(Principal actor,@PathVariable UUID id) { return consent.summary(user(actor),id,false); }

  @GetMapping("/research/consent-requests/me")
  Page<Participation> requests(Principal actor,@RequestParam(defaultValue="0") @Min(0) int page,
      @RequestParam(defaultValue="20") @Min(1) @Max(50) int size,@RequestParam(defaultValue="") @Size(max=12) String status) {
    return consent.list(user(actor),false,status,page,size);
  }

  @GetMapping("/research/consent-requests/{id}")
  Participation request(Principal actor,@PathVariable UUID id) { return consent.get(user(actor),id,false); }

  @PostMapping("/research/consent-requests/{id}/grant")
  Participation grant(Principal actor,@PathVariable UUID id,@Valid @RequestBody Grant input) {
    return consent.decide(user(actor),id,input);
  }

  @PostMapping("/research/consent-requests/{id}/decline")
  Participation decline(Principal actor,@PathVariable UUID id) { return consent.decide(user(actor),id,null); }

  @GetMapping("/research/consents/me")
  Page<Participation> consents(Principal actor,@RequestParam(defaultValue="0") @Min(0) int page,
      @RequestParam(defaultValue="20") @Min(1) @Max(50) int size,@RequestParam(defaultValue="") @Size(max=12) String status) {
    return consent.list(user(actor),true,status,page,size);
  }

  @GetMapping("/research/consents/{id}")
  Participation receipt(Principal actor,@PathVariable UUID id) { return consent.get(user(actor),id,true); }

  @PostMapping("/research/consents/{id}/withdraw")
  Participation withdraw(Principal actor,@PathVariable UUID id) { return consent.withdraw(user(actor),id); }

  @GetMapping("/research/consents/{id}/history")
  Page<AuditEvent> consentHistory(Principal actor,@PathVariable UUID id,
      @RequestParam(defaultValue="0") @Min(0) int page,@RequestParam(defaultValue="20") @Min(1) @Max(50) int size) {
    return consent.history(user(actor),id,page,size);
  }

  @PostMapping("/research/projects/{id}/datasets/generate")
  @ResponseStatus(HttpStatus.ACCEPTED)
  Job generate(Principal actor,@PathVariable UUID id,@Valid @RequestBody(required=false) DatasetInput input) {
    return datasets.generate(user(actor),id,input == null ? null : input.categories());
  }

  @GetMapping("/research/projects/{id}/datasets")
  Page<Dataset> datasets(Principal actor,@PathVariable UUID id,
      @RequestParam(defaultValue="0") @Min(0) int page,@RequestParam(defaultValue="20") @Min(1) @Max(50) int size) {
    return datasets.list(user(actor),id,false,page,size);
  }

  @GetMapping("/research/dataset-jobs/{id}")
  Job job(Principal actor,@PathVariable UUID id) { return datasets.readJob(user(actor),id); }

  @GetMapping("/research/datasets/{id}")
  Dataset dataset(Principal actor,@PathVariable UUID id) { return datasets.metadata(user(actor),id); }

  @GetMapping("/research/datasets/{id}/analytics")
  ResponseEntity<Snapshot> analytics(Principal actor,@PathVariable UUID id,@RequestParam(required=false) Category category) {
    UUID researcher = user(actor);
    datasets.authorize(researcher,id,false);
    Snapshot stored = datasets.load(id);
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(datasets.recordView(researcher,id,stored,category));
  }

  @PostMapping("/research/datasets/{id}/exports")
  @ResponseStatus(HttpStatus.CREATED)
  Export export(Principal actor,@PathVariable UUID id) { return datasets.requestExport(user(actor),id); }

  @GetMapping("/research/exports/{id}/download")
  ResponseEntity<byte[]> download(Principal actor,@PathVariable UUID id) {
    UUID researcher = user(actor);
    UUID dataset = datasets.authorizeExport(researcher,id,false);
    byte[] data = datasets.csv(datasets.load(dataset));
    datasets.authorizeExport(researcher,id,true);
    return ResponseEntity.ok().cacheControl(CacheControl.noStore())
        .header(HttpHeaders.CONTENT_DISPOSITION,ContentDisposition.attachment().filename("healthbridge-synthetic-research.csv").build().toString())
        .header("X-Content-Type-Options","nosniff").contentType(new MediaType("text","csv",java.nio.charset.StandardCharsets.UTF_8)).body(data);
  }

  @GetMapping("/admin/research/projects")
  Page<ProjectView> adminProjects(Principal actor,@RequestParam(defaultValue="") @Size(max=24) String status,
      @RequestParam(defaultValue="") @Size(max=120) String search,
      @RequestParam(defaultValue="0") @Min(0) int page,@RequestParam(defaultValue="20") @Min(1) @Max(50) int size) {
    return projects.list(user(actor),true,status,search,page,size);
  }

  @GetMapping("/admin/research/projects/{id}")
  Details adminProject(Principal actor,@PathVariable UUID id) { return projects.read(user(actor),id,true); }

  @GetMapping("/admin/research/projects/{id}/versions")
  Page<Version> adminVersions(Principal actor,@PathVariable UUID id,
      @RequestParam(defaultValue="0") @Min(0) int page,@RequestParam(defaultValue="20") @Min(1) @Max(50) int size) {
    return projects.versions(user(actor),id,true,page,size);
  }

  @GetMapping("/admin/research/projects/{id}/datasets")
  Page<Dataset> adminDatasets(Principal actor,@PathVariable UUID id,
      @RequestParam(defaultValue="0") @Min(0) int page,@RequestParam(defaultValue="20") @Min(1) @Max(50) int size) {
    return datasets.list(user(actor),id,true,page,size);
  }

  @GetMapping("/admin/research/projects/{id}/participation-summary")
  Summary adminParticipation(Principal actor,@PathVariable UUID id) { return consent.summary(user(actor),id,true); }

  @PostMapping("/admin/research/projects/{id}/{decision:approve|reject|request-changes|suspend}")
  Details review(Principal actor,@PathVariable UUID id,@PathVariable String decision,@Valid @RequestBody ReviewInput input) {
    Decision result = switch (decision) {
      case "approve" -> Decision.APPROVED;
      case "reject" -> Decision.REJECTED;
      case "request-changes" -> Decision.CHANGES_REQUESTED;
      case "suspend" -> Decision.SUSPENDED;
      default -> throw new IllegalArgumentException("Unknown research action");
    };
    return projects.review(user(actor),id,result,input);
  }

  @GetMapping("/admin/research/statistics")
  Map<String,Long> statistics(Principal actor) { return projects.statistics(user(actor)); }

  @GetMapping("/admin/research/audit-events")
  Page<AdminAuditEvent> audit(Principal actor,@RequestParam(required=false) UUID projectId,
      @RequestParam(defaultValue="0") @Min(0) int page,@RequestParam(defaultValue="20") @Min(1) @Max(50) int size) {
    return projects.adminAudit(user(actor),projectId,page,size);
  }

  private UUID user(Principal principal) { return UUID.fromString(principal.getName()); }
}
