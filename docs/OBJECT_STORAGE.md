# Private medical document storage

HealthBridge uses the MinIO Java SDK behind the `ObjectStorageService` interface. Medical record and clinical services use that interface without depending on the SDK. New development and release installations use a pinned Silo image, a maintained MinIO-compatible S3 server, and provision a private bucket with a dedicated application user. The root credentials are for container provisioning. Production deployments keep administrative credentials out of the application runtime and supply a dedicated bucket per database environment.

| Configuration | Purpose |
| --- | --- |
| `MINIO_ENDPOINT` | MinIO server URI. Local default is `http://127.0.0.1:9000`. |
| `MINIO_ACCESS_KEY` and `MINIO_SECRET_KEY` | Scoped application credentials for the medical object prefix. |
| `MINIO_ROOT_USER` and `MINIO_ROOT_PASSWORD` | Local Compose provisioner credentials. |
| `MINIO_MEDICAL_RECORDS_BUCKET` | Dedicated private bucket. Local default is `medical-records`. |
| `MINIO_PORT` and `MINIO_CONSOLE_PORT` | Local loopback API and console ports, 9000 and 9001. |
| `HEALTHBRIDGE_MEDICAL_MAX_FILE_SIZE` and `HEALTHBRIDGE_MEDICAL_MAX_REQUEST_SIZE` | Per-file and HTTP multipart limits. Defaults are 20 MB and 21 MB. |
| `healthbridge.medical.concurrent-uploads` | Bounded active validation and upload work. Default is four. |
| `healthbridge.medical.orphan-grace` | Grace period before recovery of abandoned uploads or unidentified objects. Default is one hour. |
| `HEALTHBRIDGE_CLAMD_HOST` and `HEALTHBRIDGE_CLAMD_PORT` | Local or controlled clamd endpoint, with port 3310 by default. |
| `HEALTHBRIDGE_MEDICAL_DEV_ALLOW_UNSCANNED` | Explicit bypass for development validation. Defaults to false and also requires the `dev` profile. |

The new storage image wraps the pinned Silo server and bundled mcli release `RELEASE.2026-12-16T00-00-00Z`. Compatibility entry points retain the existing `MINIO_*` configuration and local initialization scripts. Existing development containers are retained by the launcher until the operator performs a backup and storage migration. The release uses a new named object volume and the [verified migration procedure](OPERATIONS_RUNBOOK.md#stage-8-data-migration-for-an-existing-release) for pre-existing data. Use volume or server-side encryption, encrypted PostgreSQL volumes and backups, and tightly scoped credentials. Place the multipart spool and validation scratch files on restricted, encrypted temporary storage. The loopback development stack uses HTTP and relies on the host for at-rest protections. [Silo project](https://github.com/pgsty/silo) · [MinIO Java SDK](https://minio-java.min.io/io/minio/MinioClient.html)

## Upload, quarantine and recovery

```mermaid
sequenceDiagram
    participant A as Authenticated uploader
    participant S as Medical documents
    participant D as PostgreSQL
    participant M as MinIO
    participant C as Scanner
    A->>S: Multipart PDF, JPEG or PNG
    S->>D: Authorize and reserve UPLOADING document and random object key
    S->>S: Stream to temporary file, validate structure and compute SHA-256
    S->>M: Upload into private bucket
    S->>M: Read back and verify size and SHA-256
    S->>D: Persist QUARANTINED state
    S->>C: Check validated bytes
    alt Safety checks pass
      S->>D: Mark AVAILABLE and audit publication
    else Scanner unavailable
      S->>D: Retain QUARANTINED
    else Rejected or transfer fails
      S->>D: Record failure and queue cleanup
    end
    S-->>A: Return safe metadata or an error
```

Validation checks the filename, MIME type, signature, size and document structure. The image decoder verifies format and bounds image dimensions. PDFBox checks structure and rejects encryption and known active content such as embedded files and JavaScript actions. These checks are distinct from malware scanning. Only `PASSED` means clamd returned a clean verdict. `DEVELOPMENT_BYPASS` identifies an explicit development fixture path. In other environments an unavailable scanner leaves files quarantined. Scan retries run against validated bytes in the private bucket.

```mermaid
flowchart TD
    U[Committed UPLOADING row] --> X[Upload interrupted or database temporarily unavailable]
    X --> R[Reconcile after grace period]
    R --> P[Mark failed, clear object reference and persist cleanup job]
    P --> C{Any document references the object?}
    C -->|Yes| K[Keep object]
    C -->|No| D[Idempotent MinIO delete]
    D -->|Unavailable| P
    D -->|Success| F[Remove cleanup job]
    O[Unreferenced old object from prefix listing] --> C
```

PostgreSQL commits references and lifecycle transitions in short transactions. MinIO transfers and scanner calls take place outside them. An interrupted upload retains its pending row until reconciliation. Explicit failure queues deletion without referencing the rejected object from the document row. The reconciler retries failed deletions, protects referenced objects, and applies the grace period before cleaning up unknown objects. Use a dedicated bucket for each PostgreSQL database, since recovery compares object keys with the configured database. Operational storage totals count referenced metadata and report a cleanup backlog separately.
