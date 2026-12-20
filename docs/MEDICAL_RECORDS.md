# Stage 5 medical records

Patients manage medical documents, view finalized consultation notes and issued prescriptions, and control access to specific records. Verified doctors use the records workspace for their assigned appointments. Administrators see storage and audit aggregates and manage categories.

```mermaid
flowchart LR
    UI[React medical portal] --> API[Medical record and clinical APIs]
    API --> Auth[Record authorization]
    API --> Records[Records and immutable versions]
    API --> Access[Requests and grants]
    API --> Transfer[Document validation and transfer]
    Transfer --> Scanner[Local document scanner]
    Transfer --> Storage[Object storage interface]
    Storage --> MinIO[(Private MinIO bucket)]
    Records --> DB[(PostgreSQL)]
    Access --> DB
    Auth --> DB
    Transfer --> DB
    API --> Audit[Audit events]
    Records --> Notices[In-app notifications]
    Access --> Notices
    Audit --> DB
    Notices --> DB
```

## Patient records and clinical documentation

A patient can create a record in an active category, attach a document, edit metadata with an expected version, or archive it. The patient record list filters by title, category, date or appointment and offers a chronological view. Patients can supplement a finalized clinical record with a separate linked record. The supplemental record retains its own visibility and sharing permissions.

Clinical notes and prescriptions belong to the verified clinician assigned to the appointment. Draft creation begins at check-in. An appointment must be completed before its note is finalized or its prescription issued. A clinician types each field and medication item. Publishing is explicit, and prescriptions require at least one medication item. Patients see published content and its version history. The original booking, cancellation, rescheduling and waiting-list operations retain their existing transactions.

Every change creates a new immutable version. For clinical records, published versions include a snapshot of the clinical body. Each prescription version has its own structured items. Draft versions remain restricted to the author. Subsequent corrections require a reason and the current expected version. PostgreSQL locks the record row while a service validates the expected version, inserts the next version and updates the head. A mismatched version returns HTTP 409.

```mermaid
sequenceDiagram
    participant Editor
    participant API as Record service
    participant DB as PostgreSQL
    Editor->>API: Update with expected version and reason
    API->>DB: Lock current record row
    alt Version matches
      API->>DB: Insert immutable version and update head
      API->>DB: Append version audit event
      API-->>Editor: Return updated version
    else Version changed
      API-->>Editor: HTTP 409 reload required
    end
```

## Synthetic demonstration

Set `HEALTHBRIDGE_DEV_SEED=true`, `HEALTHBRIDGE_MEDICAL_DEMO_SEED=true`, and a unique local `HEALTHBRIDGE_MEDICAL_DEMO_PASSWORD` before startup. The optional demo account is `medical-demo@example.test`. The fixture uses Dr. Mira Example and Example Community Hospital and adds a synthetic completed consultation, records, notes, prescription items, document samples and access decisions. Its generated PDF documents are labeled synthetic. Enable the explicitly development-only scanning bypass to make files available without a local scanner. A configured scanner takes precedence.

The Chrome verification script creates unique synthetic users and an eligible appointment through the actual APIs and uses the UI for the rest of the workflow. See the [storage guide](OBJECT_STORAGE.md), [access control guide](RECORD_ACCESS_CONTROL.md), [API reference](API.md) and [project status](PROJECT_STATUS.md).
