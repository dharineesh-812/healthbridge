
# Research datasets and CSV export

A project has at most one generating dataset. Identical active generation requests return the existing job. A bounded scheduler claims PostgreSQL jobs and prepares a fixed aggregate from eligible active consents. PostgreSQL stores the release metadata, SHA-256 checksum, private membership and job state. The private MinIO bucket stores the aggregate JSON below the research object prefix. The medical object reconciler scans only its own prefix.

```mermaid
sequenceDiagram
  participant R as Researcher
  participant DB as PostgreSQL
  participant W as Research worker
  participant M as Private MinIO
  R->>DB: Request generation for active approved version
  W->>DB: Lock project and claim pending job
  W->>DB: Select eligible active consents
  W->>W: Generalize, suppress and build aggregate
  W->>M: Upload candidate outside the transaction
  W->>DB: Lock project and recheck version, status and every contributor
  alt Authorized and privacy checks pass
    W->>DB: Atomically publish metadata, membership and audit
  else Scope or consent changed
    W->>DB: Record failure or cancellation
    W->>M: Remove candidate object
  end
```

Access requires the verified owner, a currently active approved revision, an available unexpired dataset and current contributing grants. A download ticket expires after 24 hours, can be used once, and is rate limited per owner. Export also requires administrator approval and express export permission from every contributor. Authorization is checked before reading storage and again after assembling the response. The delivery boundary is the final authorized response, so a later revocation cannot undo bytes already allowed for delivery. The checked object is read into a bounded buffer. CSV responses prevent caching and MIME sniffing.

```mermaid
flowchart TD
  W[Consent withdrawal or project closure] --> L[Lock project]
  L --> I[Invalidate affected dataset metadata]
  I --> X[Reject new analytics and download authorizations]
  I --> A[Append audit and notify researcher]
  I --> C[Scheduled storage cleanup]
  X --> N[New release only if remaining consents and privacy checks allow]
```

Retention is bounded by the approved retention period, study end, and earliest contributing consent expiry. A scheduled pass marks closure, fails stale jobs, and removes unavailable objects after a short safety window. Metadata and audit history remain. See [privacy scope and limitations](DATA_PRIVACY.md).
