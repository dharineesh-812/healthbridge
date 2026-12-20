package com.healthbridge.medicalrecord;

import static com.healthbridge.medicalrecord.MedicalModels.*;
import static com.healthbridge.infrastructure.cache.ReferenceCache.Region.RECORD_CATEGORIES;
import com.fasterxml.jackson.core.type.TypeReference;
import com.healthbridge.infrastructure.cache.ReferenceCache;
import io.micrometer.core.instrument.MeterRegistry;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.*;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1/medical-records")
@Tag(name="Medical records")
class MedicalRecordApi {
  private final MedicalRecords records;
  private final MedicalDocuments documents;
  private final MedicalRecordAccess access;
  private final MedicalRecordAuthorization authorization;
  private final MedicalAudit audit;
  private final com.healthbridge.document.DocumentValidation validation;
  private final ReferenceCache cache;
  private final MeterRegistry metrics;

  MedicalRecordApi(MedicalRecords records,MedicalDocuments documents,MedicalRecordAccess access,
      MedicalRecordAuthorization authorization,MedicalAudit audit,com.healthbridge.document.DocumentValidation validation,
      ReferenceCache cache,MeterRegistry metrics) {
    this.records = records;
    this.documents = documents;
    this.access = access;
    this.authorization = authorization;
    this.audit = audit;
    this.validation = validation;
    this.cache=cache;
    this.metrics=metrics;
  }

  @GetMapping("/categories")
  List<Category> categories(Authentication auth) {
    var actor = Actor.from(auth);
    if (actor.role()!=Role.PATIENT) authorization.verifiedDoctor(actor,"RECORD_CATEGORIES");
    return cache.get(RECORD_CATEGORIES,"active",new TypeReference<>() {},() -> records.categories(false));
  }

  @GetMapping("/upload-limits")
  Map<String,Object> limits(Authentication auth) {
    var actor = Actor.from(auth);
    if (actor.role()!=Role.PATIENT) authorization.verifiedDoctor(actor,"UPLOAD_LIMITS");
    return Map.of("maxBytes",validation.maximum(),"types",List.of("application/pdf","image/jpeg","image/png"));
  }

  @GetMapping("/summary")
  Map<String,Object> summary(Authentication auth) { return records.patientSummary(Actor.from(auth)); }

  @PostMapping
  @ResponseStatus(HttpStatus.CREATED)
  RecordDetail create(Authentication auth,@Valid @RequestBody RecordInput input) { return records.create(Actor.from(auth),input); }

  @GetMapping("/me")
  Page<RecordCard> list(Authentication auth,@RequestParam(required=false) @Size(max=180) String title,
      @RequestParam(required=false) UUID categoryId,@RequestParam(required=false) LocalDate from,
      @RequestParam(required=false) LocalDate until,@RequestParam(required=false) UUID appointmentId,
      @RequestParam(defaultValue="false") boolean archived,
      @RequestParam(defaultValue="0") @Min(0) int page,@RequestParam(defaultValue="20") @Min(1) @Max(100) int size) {
    return records.patientList(Actor.from(auth),new Search(title,categoryId,from,until,appointmentId,archived),page,size);
  }

  @GetMapping("/{id}")
  RecordDetail detail(Authentication auth,@PathVariable UUID id) { return records.detail(Actor.from(auth),id); }

  @PutMapping("/{id}")
  RecordDetail update(Authentication auth,@PathVariable UUID id,@Valid @RequestBody RecordUpdate input) {
    return records.update(Actor.from(auth),id,input);
  }

  @PatchMapping("/{id}/archive")
  RecordDetail archive(Authentication auth,@PathVariable UUID id,@Valid @RequestBody Change input) {
    return records.archive(Actor.from(auth),id,input);
  }

  @GetMapping("/{id}/versions")
  Page<Version> versions(Authentication auth,@PathVariable UUID id,@RequestParam(defaultValue="0") @Min(0) int page,
      @RequestParam(defaultValue="20") @Min(1) @Max(100) int size) { return records.versions(Actor.from(auth),id,page,size); }

  @PostMapping(value="/{id}/documents",consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
  @ResponseStatus(HttpStatus.CREATED)
  Document upload(Authentication auth,@PathVariable UUID id,@RequestPart("file") MultipartFile file) {
    try { return documents.upload(Actor.from(auth),id,file); }
    catch (RuntimeException failure) {
      metrics.counter("healthbridge.medical.upload","outcome","failed").increment();
      throw failure;
    }
  }

  @GetMapping("/{id}/documents")
  List<Document> documents(Authentication auth,@PathVariable UUID id) { return documents.list(Actor.from(auth),id); }

  @GetMapping("/{id}/documents/{document}/download")
  ResponseEntity<InputStreamResource> download(Authentication auth,@PathVariable UUID id,@PathVariable UUID document) {
    var download = documents.download(Actor.from(auth),id,document);
    var file = download.document();
    var disposition = ContentDisposition.attachment().filename(file.filename(),StandardCharsets.UTF_8).build();
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentLength(file.fileSize())
        .contentType(MediaType.parseMediaType(file.contentType())).header(HttpHeaders.CONTENT_DISPOSITION,disposition.toString())
        .header("X-Content-Type-Options","nosniff").header("Cross-Origin-Resource-Policy","same-origin")
        .header("Content-Security-Policy","sandbox").body(new InputStreamResource(download.input()));
  }

  @PostMapping("/{id}/access-requests")
  @ResponseStatus(HttpStatus.CREATED)
  AccessRequest request(Authentication auth,@PathVariable UUID id,@Valid @RequestBody RequestInput input) {
    return access.request(Actor.from(auth),id,input);
  }

  @GetMapping("/access-requests/me")
  Page<AccessRequest> requests(Authentication auth,@RequestParam(defaultValue="0") @Min(0) int page,
      @RequestParam(defaultValue="20") @Min(1) @Max(100) int size) { return access.inbox(Actor.from(auth),page,size); }

  @GetMapping("/access-grants/durations")
  List<Integer> durations(Authentication auth) { return access.durations(Actor.from(auth)); }

  @PostMapping("/access-requests/{id}/approve")
  Grant approve(Authentication auth,@PathVariable UUID id,@Valid @RequestBody Approval approval) {
    return access.approve(Actor.from(auth),id,approval);
  }

  @PostMapping("/access-requests/{id}/reject")
  AccessRequest reject(Authentication auth,@PathVariable UUID id) { return access.reject(Actor.from(auth),id); }

  @GetMapping("/access-grants/me")
  Page<Grant> grants(Authentication auth,@RequestParam(required=false) UUID recordId,
      @RequestParam(defaultValue="0") @Min(0) int page,@RequestParam(defaultValue="20") @Min(1) @Max(100) int size) {
    return access.grants(Actor.from(auth),recordId,page,size);
  }

  @PostMapping("/access-grants/{id}/revoke")
  Grant revoke(Authentication auth,@PathVariable UUID id) { return access.revoke(Actor.from(auth),id); }

  @GetMapping("/{id}/access-history")
  Page<AuditEvent> history(Authentication auth,@PathVariable UUID id,@RequestParam(defaultValue="0") @Min(0) int page,
      @RequestParam(defaultValue="20") @Min(1) @Max(100) int size) {
    var actor = Actor.from(auth);
    authorization.patient(actor,"ACCESS_HISTORY");
    authorization.view(actor,id,"ACCESS_HISTORY");
    return audit.history(actor.id(),id,page,size);
  }

  @GetMapping("/access-history/me")
  Page<AuditEvent> history(Authentication auth,@RequestParam(defaultValue="0") @Min(0) int page,
      @RequestParam(defaultValue="20") @Min(1) @Max(100) int size) {
    var actor = Actor.from(auth);
    authorization.patient(actor,"ACCESS_HISTORY");
    return audit.history(actor.id(),null,page,size);
  }
}
