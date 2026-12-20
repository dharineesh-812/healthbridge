package com.healthbridge.medicalrecord;

import static com.healthbridge.medicalrecord.MedicalAudit.*;
import static com.healthbridge.medicalrecord.MedicalModels.*;
import com.healthbridge.document.*;
import com.healthbridge.document.DocumentSecurityScanner.Result;
import com.healthbridge.infrastructure.ScheduledLeases;
import com.healthbridge.storage.*;
import jakarta.annotation.PreDestroy;
import java.io.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@Service
class MedicalDocuments {
  record Download(Document document,InputStream input) {}
  private record Pending(UUID id,UUID record,UUID patient,UUID actor,String key,String checksum) {}
  private record Transfer(Document document,String key,int version,OffsetDateTime availableAt) {}

  private final JdbcTemplate db;
  private final TransactionTemplate tx;
  private final MedicalRecordAuthorization authorization;
  private final MedicalRecords records;
  private final ObjectStorageService storage;
  private final DocumentValidation validation;
  private final DocumentSecurityScanner scanner;
  private final MedicalAudit audit;
  private final ScheduledLeases leases;
  private final Semaphore slots;
  private final Duration grace;
  private final ExecutorService recovery = Executors.newSingleThreadExecutor();
  private final AtomicBoolean sweeping = new AtomicBoolean();
  private String orphanCursor;

  MedicalDocuments(JdbcTemplate db,PlatformTransactionManager manager,MedicalRecordAuthorization authorization,
      MedicalRecords records,ObjectStorageService storage,DocumentValidation validation,DocumentSecurityScanner scanner,
      MedicalAudit audit,ScheduledLeases leases,@Value("${healthbridge.medical.concurrent-uploads:4}") int concurrent,
      @Value("${healthbridge.medical.orphan-grace:PT1H}") Duration grace) {
    if (concurrent<1 || grace.compareTo(Duration.ofMinutes(5))<0)
      throw new IllegalArgumentException("Invalid medical document transfer settings");
    this.db = db;
    tx = new TransactionTemplate(manager);
    this.authorization = authorization;
    this.records = records;
    this.storage = storage;
    this.validation = validation;
    this.scanner = scanner;
    this.audit = audit;
    this.leases = leases;
    slots = new Semaphore(concurrent);
    this.grace = grace;
  }

  Document upload(Actor actor,UUID record,MultipartFile file) {
    if (!slots.tryAcquire()) throw MedicalErrors.busy();
    Pending pending = null;
    Path scratch = null;
    try {
      var permit = authorization.view(actor,record,"DOCUMENT_UPLOAD");
      DocumentValidation.FileType type;
      try {
        type = validation.metadata(file.getOriginalFilename(),file.getContentType(),file.getSize());
      } catch (ResponseStatusException e) {
        audit.failed(actor.id(),permit.head().patient(),record,null,"DOCUMENT_UPLOAD","FILE_METADATA_VALIDATION");
        throw e;
      }
      pending = tx.execute(status -> begin(actor,record,file.getSize(),type));
      scratch = Files.createTempFile("healthbridge-medical-",".upload");
      DocumentValidation.Content content;
      try (var source = file.getInputStream()) {
        content = validation.copyAndValidate(source,scratch,type);
      } catch (ResponseStatusException e) {
        discard(pending,DocumentState.REJECTED,"FILE_CONTENT_VALIDATION",null);
        throw e;
      }
      try (var input = Files.newInputStream(scratch)) {
        storage.uploadObject(pending.key(),input,content.size(),type.mime());
      }
      try (var stored = storage.downloadObject(pending.key())) {
        if (!content.equals(validation.checksum(stored))) throw new IOException("Stored document checksum mismatch");
      }
      var id = pending.id();
      int changed = db.update("""
          UPDATE medical_record_documents SET document_status='QUARANTINED',checksum=?,file_size=?,updated_at=clock_timestamp()
          WHERE id=? AND document_status='UPLOADING'
          """,content.checksum(),content.size(),id);
      if (changed!=1) {
        queueCleanup(pending.key());
        throw MedicalErrors.conflict("The upload expired before processing completed.");
      }
      return complete(pending,scanner.scan(scratch));
    } catch (IOException | StorageUnavailable e) {
      if (pending!=null) discard(pending,DocumentState.FAILED,"TRANSFER_OR_INTEGRITY_FAILURE",null);
      throw MedicalErrors.unavailable();
    } catch (RuntimeException e) {
      // The pending row protects the object if the database is temporarily unreachable.
      if (pending!=null && !(e instanceof ResponseStatusException)) {
        try { discard(pending,DocumentState.FAILED,"UPLOAD_INTERRUPTED",null); }
        catch (RuntimeException recoveryPending) { e.addSuppressed(recoveryPending); }
      }
      throw e;
    } finally {
      deleteScratch(scratch);
      slots.release();
    }
  }

  private Pending begin(Actor actor,UUID record,long size,DocumentValidation.FileType type) {
    var head = authorization.authorizedAttachment(actor,record);
    long count = db.queryForObject("""
        SELECT count(*) FROM medical_record_documents f JOIN medical_record_versions v ON v.id=f.medical_record_version_id
        WHERE v.medical_record_id=? AND f.document_status IN ('UPLOADING','QUARANTINED','AVAILABLE')
        """,Long.class,record);
    if (count>=100) throw MedicalErrors.conflict("This record already has the maximum number of documents.");
    var id = UUID.randomUUID();
    String key = "medical/"+UUID.randomUUID();
    db.update("""
        INSERT INTO medical_record_documents(id,medical_record_version_id,storage_object_key,original_filename,safe_display_filename,
          content_type,file_size,document_status,uploaded_by_user_id) VALUES (?,?,?,?,?,?,?,'UPLOADING',?)
        """,id,records.version(record,head.version()).id(),key,type.filename(),type.filename(),type.mime(),size,actor.id());
    return new Pending(id,record,head.patient(),actor.id(),key,null);
  }

  private Document complete(Pending pending,Result result) {
    if (result==Result.REJECTED) {
      discard(pending,DocumentState.REJECTED,"SCANNER_REJECTED",result);
      return document(pending.id());
    }
    return tx.execute(status -> {
      boolean available = result==Result.PASSED || result==Result.DEVELOPMENT_BYPASS;
      // A per-row compare-and-set also makes duplicate reconciliation workers harmless.
      String state = available ? "AVAILABLE" : "QUARANTINED";
      int changed = db.update("""
          UPDATE medical_record_documents SET document_status=?,scan_status=?,updated_at=clock_timestamp(),
            available_at=CASE WHEN ? THEN clock_timestamp() ELSE NULL END
          WHERE id=? AND document_status='QUARANTINED'
          """,state,result.name(),available,pending.id());
      if (changed==1 && available)
        audit.success(pending.actor(),pending.patient(),pending.record(),pending.id(),"DOCUMENT_UPLOADED",result.name());
      return document(pending.id());
    });
  }

  private void discard(Pending pending,DocumentState state,String reason,Result scan) {
    tx.executeWithoutResult(status -> {
      int changed = db.update("""
          UPDATE medical_record_documents SET document_status=?,failure_code=?,scan_status=?,storage_object_key=NULL,updated_at=clock_timestamp()
          WHERE id=? AND document_status IN ('UPLOADING','QUARANTINED')
          """,state.name(),reason,scan==null ? null : scan.name(),pending.id());
      if (changed==1) queueCleanup(pending.key());
    });
    audit.failed(pending.actor(),pending.patient(),pending.record(),pending.id(),"DOCUMENT_UPLOAD",reason);
  }

  List<Document> list(Actor actor,UUID record) {
    var permit = authorization.view(actor,record,"DOCUMENT_LIST");
    audit.success(actor.id(),permit.head().patient(),record,null,"DOCUMENTS_VIEWED","DOCUMENT_LIST");
    return records.documents(permit);
  }

  Download download(Actor actor,UUID record,UUID document) {
    var permit = authorization.view(actor,record,"DOCUMENT_DOWNLOAD");
    var row = db.query("""
        SELECT f.*,v.version_number FROM medical_record_documents f JOIN medical_record_versions v ON v.id=f.medical_record_version_id
        WHERE v.medical_record_id=? AND f.id=?
        """,(r,i) -> new Transfer(MedicalRecords.document(r),r.getString("storage_object_key"),
        r.getInt("version_number"),time(r,"available_at")),record,document).stream().findFirst()
        .orElseThrow(() -> authorization.denied(actor,permit.head(),null,"DOCUMENT_DOWNLOAD"));
    if (row.document().status()!=DocumentState.AVAILABLE ||
        !permit.canReadDocument(row.version(),row.availableAt(),true)) {
      throw authorization.denied(actor,permit.head(),document,"DOCUMENT_DOWNLOAD");
    }
    InputStream input;
    try { input = storage.downloadObject(row.key()); }
    catch (StorageUnavailable e) {
      audit.failed(actor.id(),permit.head().patient(),record,document,"DOCUMENT_DOWNLOAD","STORAGE_UNAVAILABLE");
      throw MedicalErrors.unavailable();
    }
    try {
      var current = authorization.view(actor,record,"DOCUMENT_DOWNLOAD");
      if (!current.canReadDocument(row.version(),row.availableAt(),true))
        throw authorization.denied(actor,current.head(),document,"DOCUMENT_DOWNLOAD");
      audit.success(actor.id(),current.head().patient(),record,document,"DOCUMENT_DOWNLOADED","AUTHENTICATED_TRANSFER");
      return new Download(row.document(),input);
    } catch (RuntimeException e) {
      try { input.close(); } catch (IOException ignored) { }
      throw e;
    }
  }

  private Document document(UUID id) {
    return db.query("SELECT * FROM medical_record_documents WHERE id=?",(r,i) -> MedicalRecords.document(r),id).getFirst();
  }

  @Scheduled(fixedDelayString="${healthbridge.medical.reconciliation-ms:60000}",initialDelay=60000)
  void scheduleReconciliation() {
    if (!sweeping.compareAndSet(false,true)) return;
    recovery.execute(() -> {
      try { leases.run("medical-reconciliation",600,this::reconcile); }
      catch (RuntimeException e) {
        org.slf4j.LoggerFactory.getLogger(getClass()).warn("Medical document reconciliation deferred after a storage or database error.");
      } finally { sweeping.set(false); }
    });
  }

  public void reconcile() {
    var cutoff = OffsetDateTime.now(ZoneOffset.UTC).minus(grace);
    var abandoned = pending("UPLOADING",cutoff);
    for (var row : abandoned) discard(row,DocumentState.FAILED,"UPLOAD_ABANDONED",null);
    if (!storage.healthy()) return;
    retryQuarantine();
    for (var key : db.queryForList("""
        SELECT storage_object_key FROM medical_document_cleanup ORDER BY queued_at LIMIT 100
        """,String.class)) removeUnreferenced(key,true);
    try {
      int examined = 0;
      for (var object : storage.listObjects(orphanCursor)) {
        if (object.modifiedAt().isBefore(cutoff.toInstant())) removeUnreferenced(object.key(),false);
        orphanCursor = object.key();
        if (++examined>=100) return;
      }
      orphanCursor = null;
    } catch (StorageUnavailable ignored) {
      // An unavailable bucket is retried by the next scheduled run.
    }
  }

  private void retryQuarantine() {
    for (var row : pending("QUARANTINED",OffsetDateTime.now(ZoneOffset.UTC).minusMinutes(1))) {
      if (!slots.tryAcquire()) return;
      Path scratch = null;
      try {
        scratch = Files.createTempFile("healthbridge-medical-",".upload");
        DocumentValidation.Content content;
        var doc = document(row.id());
        var type = validation.metadata(doc.filename(),doc.contentType(),doc.fileSize());
        try (var stored = storage.downloadObject(row.key())) {
          content = validation.copyAndValidate(stored,scratch,type);
        }
        if (!Objects.equals(content.checksum(),row.checksum()) || content.size()!=doc.fileSize()) {
          discard(row,DocumentState.FAILED,"STORED_CHECKSUM_MISMATCH",null);
          continue;
        }
        complete(row,scanner.scan(scratch));
      } catch (ResponseStatusException e) {
        discard(row,DocumentState.REJECTED,"STORED_FILE_VALIDATION",null);
      } catch (IOException | StorageUnavailable e) {
        // Keep the object quarantined while its integrity or scan cannot be verified.
      } finally {
        deleteScratch(scratch);
        slots.release();
      }
    }
  }

  private List<Pending> pending(String state,OffsetDateTime cutoff) {
    return db.query("""
        SELECT f.id,f.uploaded_by_user_id,f.storage_object_key,f.checksum,r.id AS record_id,r.patient_id
        FROM medical_record_documents f JOIN medical_record_versions v ON v.id=f.medical_record_version_id
        JOIN medical_records r ON r.id=v.medical_record_id
        WHERE f.document_status=? AND f.updated_at<? ORDER BY f.updated_at,f.id LIMIT 25
        """,(r,i) -> new Pending(id(r,"id"),id(r,"record_id"),id(r,"patient_id"),id(r,"uploaded_by_user_id"),
        r.getString("storage_object_key"),r.getString("checksum")),state,cutoff);
  }

  private void queueCleanup(String key) {
    db.update("INSERT INTO medical_document_cleanup(storage_object_key) VALUES (?) ON CONFLICT DO NOTHING",key);
  }

  private boolean removeUnreferenced(String key,boolean queued) {
    if (Boolean.TRUE.equals(db.queryForObject("""
        SELECT EXISTS(SELECT 1 FROM medical_record_documents WHERE storage_object_key=?)
        """,Boolean.class,key))) return false;
    try {
      storage.deleteObject(key);
      if (queued) db.update("DELETE FROM medical_document_cleanup WHERE storage_object_key=?",key);
      return true;
    } catch (StorageUnavailable e) {
      return false;
    }
  }

  private static void deleteScratch(Path path) {
    if (path!=null) {
      try { Files.deleteIfExists(path); } catch (IOException ignored) { }
    }
  }

  @PreDestroy
  void close() { recovery.shutdownNow(); }
}
