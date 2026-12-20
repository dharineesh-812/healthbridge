# Medical record access control

Spring Security identifies the actor and role on every request. The authorization service checks record ownership, clinician approval, authorship, assigned appointment, and explicit access grants as appropriate. Patients can access their own records and published clinical versions. A verified author can access their own clinical drafts and finalized records. Appointment assignment enables the relevant clinical workspace and access requests. Other records require a separate patient grant.

## Patient approval and revocation

```mermaid
sequenceDiagram
    participant D as Assigned verified doctor
    participant S as Record access service
    participant P as Patient
    participant DB as PostgreSQL
    D->>S: Request explicit record reference, purpose and scope
    S->>DB: Verify appointment and record patient match
    S-->>P: In-app access request notice
    P->>S: Approve selected scope and duration
    S->>DB: Pin current version and document availability cutoff
    S-->>D: In-app access approval
    D->>S: View pinned record or request authorized download
    P->>S: Revoke grant
    S->>DB: Revoke grant and append audit
    D->>S: Try another read
    S-->>D: HTTP 404
```

A doctor supplies a record reference provided by the patient and can see the approved record title after approval. The patient sees the doctor and hospital, the specific record, requested scope, appointment and purpose. The default durations are 24 hours, seven days and 30 days. Approval can narrow the requested scope. `READ` allows the authorized version and document metadata. `DOWNLOAD` also allows transfer of already-available documents.

A grant pins the current record version and approval time. It allows earlier published versions and documents already available at the time of approval. Later versions and newly available documents require fresh authorization. Archived records are no longer available through grants. Revocation and timestamp-based expiration are enforced on subsequent authorization checks. Revocation cannot retrieve a previously downloaded or already-rendered copy. A housekeeping job records expiration and sends a brief in-app notification.

## Secure downloads and auditing

```mermaid
flowchart LR
  Request[Authenticated document request] --> Authorization[Check owner or current grant]
  Authorization --> Scope[Check record version and document availability]
  Scope --> Audit[Record the access decision]
  Audit --> Private[Stream from private object storage if authorized]
```

```mermaid
sequenceDiagram
    participant U as Authenticated user
    participant API as Download endpoint
    participant DB as Authorization and audit
    participant M as Private MinIO bucket
    U->>API: Request record and document IDs
    API->>DB: Verify document association, availability and download scope
    API->>M: Open private object stream
    API->>DB: Recheck authorization and record audit event
    API-->>U: Stream attachment with no-store and nosniff
```

All document downloads go through the backend. The response is an attachment with a safe display filename, no caching and MIME sniffing disabled. Researchers and administrators do not receive clinical access through their roles. Operational administrator endpoints return aggregate events and counts. Immutable application audit entries contain actor, patient and resource references, an event and outcome, a request correlation ID and timing. Audit records exclude clinical content, credentials, binary data and the patient's medical details. Denials use a separate transaction so they remain recorded after a business operation fails.

Verify the implementation with the [security and browser results](PROJECT_STATUS.md). See [medical records](MEDICAL_RECORDS.md) for the versioning workflow.
