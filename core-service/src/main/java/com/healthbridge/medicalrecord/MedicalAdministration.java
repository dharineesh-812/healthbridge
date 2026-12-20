package com.healthbridge.medicalrecord;

import static com.healthbridge.medicalrecord.MedicalModels.*;
import com.healthbridge.storage.ObjectStorageService;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/admin")
@Tag(name="Medical record operations")
class MedicalAdministration {
  private final JdbcTemplate db;
  private final ObjectStorageService storage;
  private final MedicalRecords records;

  MedicalAdministration(JdbcTemplate db,ObjectStorageService storage,MedicalRecords records) {
    this.db = db;
    this.storage = storage;
    this.records = records;
  }

  @GetMapping("/medical-records/statistics")
  Map<String,Object> statistics() {
    return Map.of("records",db.queryForObject("SELECT count(*) FROM medical_records",Long.class),
        "storage",storageStatistics(),"accessRequests",db.queryForList("""
            SELECT request_status AS status,count(*) AS total FROM medical_record_access_requests GROUP BY request_status
            ORDER BY request_status
            """),"auditTotals",db.queryForList("""
            SELECT event_outcome AS outcome,count(*) AS total FROM medical_record_audit_events GROUP BY event_outcome ORDER BY outcome
            """));
  }

  @GetMapping("/storage/statistics")
  Map<String,Object> storageStatistics() {
    return db.queryForMap("""
        SELECT count(*) FILTER (WHERE document_status='AVAILABLE') AS available,
          count(*) FILTER (WHERE document_status='QUARANTINED') AS quarantined,
          count(*) FILTER (WHERE document_status='UPLOADING') AS uploading,
          (SELECT count(*) FROM medical_record_audit_events WHERE event_type='DOCUMENT_UPLOAD' AND event_outcome='FAILED') AS failures,
          COALESCE(sum(file_size) FILTER (WHERE document_status IN ('AVAILABLE','QUARANTINED')),0) AS bytes,
          (SELECT count(*) FROM medical_document_cleanup) AS cleanup_pending
        FROM medical_record_documents
        """);
  }

  @GetMapping("/storage/health")
  Map<String,String> health() { return Map.of("status",storage.healthy() ? "UP" : "DOWN"); }

  @GetMapping("/medical-records/audit-events")
  Page<Map<String,Object>> audit(@RequestParam(defaultValue="0") @Min(0) int page,
      @RequestParam(defaultValue="20") @Min(1) @Max(100) int size) {
    return page(db.queryForList("""
        SELECT date_trunc('day',occurred_at) AS day,event_type AS type,event_outcome AS outcome,count(*) AS total
        FROM medical_record_audit_events GROUP BY 1,2,3 ORDER BY 1 DESC,2,3 LIMIT ? OFFSET ?
        """,size+1,(long)page*size),page,size);
  }

  @GetMapping("/medical-record-categories")
  List<Category> categories() { return records.categories(true); }

  @PostMapping("/medical-record-categories")
  @ResponseStatus(HttpStatus.CREATED)
  Map<String,UUID> create(@Valid @RequestBody CategoryInput body) {
    return Map.of("id",db.queryForObject("""
        INSERT INTO medical_record_categories(category_code,category_name,description,active) VALUES (?,?,?,?) RETURNING id
        """,UUID.class,body.code(),body.name().strip(),body.description().strip(),body.active()));
  }

  @PutMapping("/medical-record-categories/{id}")
  Map<String,UUID> update(@PathVariable UUID id,@Valid @RequestBody CategoryInput body) {
    if (db.update("""
        UPDATE medical_record_categories SET category_name=?,description=?,active=?,updated_at=now()
        WHERE id=? AND category_code=?
        """,body.name().strip(),body.description().strip(),body.active(),id,body.code())!=1) throw MedicalErrors.denied();
    return Map.of("id",id);
  }
}
