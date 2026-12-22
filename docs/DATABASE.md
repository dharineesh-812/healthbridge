# HealthBridge database

```mermaid
erDiagram
  USERS ||--o| PATIENT_PROFILES : has
  USERS ||--o| DOCTOR_PROFILES : has
  HOSPITALS ||--o{ DOCTOR_HOSPITAL_AFFILIATIONS : hosts
  DOCTOR_PROFILES ||--o{ DOCTOR_HOSPITAL_AFFILIATIONS : uses
  DOCTOR_HOSPITAL_AFFILIATIONS ||--o{ APPOINTMENT_SLOTS : publishes
  APPOINTMENT_SLOTS ||--o{ APPOINTMENTS : records
  USERS ||--o{ APPOINTMENTS : books
  USERS ||--o{ MEDICAL_RECORDS : owns
  MEDICAL_RECORDS ||--o{ MEDICAL_RECORD_DOCUMENTS : stores
  RESEARCH_PROJECTS ||--o{ RESEARCH_CONSENTS : scopes
  RESEARCH_PROJECTS ||--o{ RESEARCH_DATASETS : releases
  RESEARCH_DATASETS ||--o{ RESEARCH_DATASET_MEMBERS : tracks
  OUTBOX_EVENTS ||--o{ PROCESSED_EVENTS : acknowledges
```

The historical relationship from slot to appointments includes cancellations. A partial unique index allows only one active booking per slot.

## Healthcare schema and legacy identity tables

PostgreSQL and Flyway manage the schema. V2 adds users, role-specific profiles, refresh tokens and administrator audit history. Hibernate validates its mapped schema at startup. Write later schema changes in new migrations so deployed checksums remain valid.

## Discovery schema

```mermaid
erDiagram
    USERS ||--o| DOCTOR_PROFILES : owns
    DOCTOR_PROFILES ||--o{ DOCTOR_SPECIALIZATIONS : has
    SPECIALIZATIONS ||--o{ DOCTOR_SPECIALIZATIONS : classifies
    SPECIALIZATIONS ||--o{ SPECIALIZATION_KEYWORDS : maps
    DOCTOR_PROFILES ||--o{ DOCTOR_HOSPITAL_AFFILIATIONS : practices_at
    HOSPITALS ||--o{ DOCTOR_HOSPITAL_AFFILIATIONS : hosts
    DOCTOR_HOSPITAL_AFFILIATIONS ||--o{ DOCTOR_SCHEDULES : schedules
    DOCTOR_SCHEDULES ||--o{ DOCTOR_SCHEDULE_EXCEPTIONS : excludes
```

| Table | Data and integrity |
| --- | --- |
| `hospitals` | Name, type, description, address, optional coordinates, business contact information, verification, and active status. Validate coordinate ranges and deactivate records with existing references. |
| `specializations` | Unique normalized name, description, and active status. |
| `doctor_specializations` | Foreign keys to doctor and specialization. Enforce uniqueness on the pair. Backfill existing profile values before switching reads and writes to the catalog. |
| `doctor_hospital_affiliations` | Foreign keys to doctor and hospital, exact numeric fee, consultation mode, affiliation status, and verification. Enforce one affiliation per doctor and hospital and a nonnegative fee. |
| `doctor_schedules` | Affiliation, day of week, wall-clock start and end, IANA time zone, duration, and active status. Validate ordered times and positive duration within the window. |
| `doctor_schedule_exceptions` | Inclusive date ranges scoped to one schedule or all schedules owned by one doctor. A check requires exactly one scope, and each scope has a date index. |
| `specialization_keywords` | Normalized term and specialization with uniqueness for each pair. The same term can suggest multiple specializations. |

Use UUID keys, explicit status values, foreign keys, and timestamps with time zone for lifecycle events. Serialize schedule writes on the doctor profile row before checking overlap across affiliations. Validate cross-time-zone and daylight-saving behavior before publishing recurring availability. Index foreign keys, common visibility and city filters, specialization lookup, and schedule day. Evaluate PostgreSQL full-text or trigram indexes for name search against measured queries.

## Appointment schema

| Table | Data and integrity |
| --- | --- |
| `appointment_slots` | A composite affiliation and doctor foreign key and a composite schedule and affiliation foreign key protect ownership. A GiST exclusion constraint rejects overlapping active doctor slots. A per-window unique key allows idempotent slot generation. |
| `appointments` | Stores a unique reference, patient, slot, clinician, mode, exact numeric fee, currency, reason and lifecycle status. A composite slot reference fixes the doctor, affiliation and UTC interval. A partial unique index allows one active appointment per slot. A GiST exclusion constraint rejects overlapping active patient appointments. |
| `appointment_status_history` | Append-only application history records actors, before/after status and slot, and the change timestamp. |
| `waitlist_entries` | A partial unique index allows one active entry per patient and slot. A second index allows only one outstanding offer per slot. Queue and expiry lookups have separate indexes. |
| `idempotency_records` | Unique user, operation and key. The record stores a request fingerprint and the original response for a bounded period. |
| `notifications` | Recipient-scoped persisted notifications indexed by creation date and unread state. |

V6 requires PostgreSQL's `btree_gist` extension. The local Compose database can install it during Flyway startup. For managed PostgreSQL, provision that extension in the target database if the migration user cannot create extensions.

## Insurance schema

Flyway V8 adds the insurance tables. Patient references point to the existing patient profile key and plan relationships use a composite provider and plan key. PostgreSQL partial uniqueness enforces one primary policy per patient. A keyed fingerprint prevents duplicate patient and provider policy registrations. Monetary values use exact numeric columns with two decimal places. Checks enforce non-negative estimates and require the two estimated contributions to sum to the snapshotted fee.

```mermaid
erDiagram
    INSURANCE_PROVIDERS ||--o{ INSURANCE_PLANS : offers
    INSURANCE_PROVIDERS ||--o{ INSURANCE_HOSPITAL_NETWORKS : configures
    INSURANCE_PLANS o|--o{ INSURANCE_HOSPITAL_NETWORKS : overrides
    HOSPITALS ||--o{ INSURANCE_HOSPITAL_NETWORKS : participates
    INSURANCE_PLANS ||--o{ INSURANCE_COVERAGE_RULES : defines
    PATIENT_PROFILES ||--o{ PATIENT_INSURANCE_POLICIES : registers
    INSURANCE_PLANS ||--o{ PATIENT_INSURANCE_POLICIES : identifies
    PATIENT_INSURANCE_POLICIES ||--o{ INSURANCE_ELIGIBILITY_CHECKS : verifies
    HOSPITALS ||--o{ INSURANCE_ELIGIBILITY_CHECKS : contextualizes
    DOCTOR_HOSPITAL_AFFILIATIONS o|--o{ INSURANCE_ELIGIBILITY_CHECKS : contextualizes
    INSURANCE_ELIGIBILITY_CHECKS ||--o| INSURANCE_PREAUTHORIZATION_REQUESTS : initiates
    INSURANCE_ELIGIBILITY_CHECKS ||--o| APPOINTMENT_INSURANCE_DETAILS : snapshots
    APPOINTMENTS ||--o| APPOINTMENT_INSURANCE_DETAILS : records
```

`insurance_configuration_revision` records changes to simulated provider, plan, network and rule configuration. A short shared lock serializes insurance attachment with administrator changes. The eligibility check indexes support patient history, provider statistics and context reuse. The policy and configuration revisions, UTC expiry, verified context, fee and active specialty identifiers determine whether an estimate can be reused. Booking and preauthorization link to the original persisted records and retain historical estimates after expiry or deactivation.

## Medical records

Flyway V9 creates categories, records, versions, documents, access requests and grants, consultation notes, prescriptions and versioned items, append-only application audit events, and the document cleanup queue. It extends the allowed in-app notification types. Flyway V10 adds same-patient supplemental links, leaving the clinical original unchanged.

```mermaid
erDiagram
    PATIENT_PROFILES ||--o{ MEDICAL_RECORDS : owns
    MEDICAL_RECORD_CATEGORIES ||--o{ MEDICAL_RECORDS : classifies
    APPOINTMENTS o|--o{ MEDICAL_RECORDS : anchors
    MEDICAL_RECORDS ||--|{ MEDICAL_RECORD_VERSIONS : versions
    MEDICAL_RECORD_VERSIONS ||--o{ MEDICAL_RECORD_DOCUMENTS : attaches
    MEDICAL_RECORDS ||--o| CONSULTATION_NOTES : describes
    MEDICAL_RECORDS ||--o| PRESCRIPTIONS : prescribes
    PRESCRIPTIONS ||--o{ PRESCRIPTION_ITEMS : contains
    MEDICAL_RECORD_VERSIONS ||--o{ PRESCRIPTION_ITEMS : snapshots
    MEDICAL_RECORDS ||--o{ MEDICAL_RECORD_ACCESS_REQUESTS : requests
    MEDICAL_RECORD_ACCESS_REQUESTS ||--o| MEDICAL_RECORD_ACCESS_GRANTS : approves
    MEDICAL_RECORD_VERSIONS ||--o{ MEDICAL_RECORD_ACCESS_GRANTS : pins
    MEDICAL_RECORDS o|--o{ MEDICAL_RECORD_AUDIT_EVENTS : tracks
    MEDICAL_RECORDS o|--o{ MEDICAL_RECORDS : supplements
```

Composite keys enforce that the doctor and patient on a clinical record match the appointment, that access requests use the same patient and an assigned clinician, and that grants refer to the requested record and an existing version. A deferred foreign key protects the current record version while transactions insert its initial or subsequent snapshot. Patient/date, appointment, document status, expiring grants and audit indexes support the principal queries. See [document recovery](OBJECT_STORAGE.md).

## Stage 6 research persistence

Flyway V11 adds research projects and their immutable revisions, administrative reviews, a synthetic participant registry, invitations, consent receipts, versioned datasets, job state, private membership, export tickets and audit events. The proposal JSON stores strictly typed application fields. Approved and granted scopes are constrained by service validation against the original categories. Composite foreign keys tie invitations, consents, dataset versions and membership to their exact project revision.

One invitation is permitted per patient and proposal version. A partial unique index prevents simultaneous generating datasets per project. Project row locks serialize changes to proposal state, consent decisions, publication and export authorization. Audit entries use independent denial transactions and ordinary application operations only insert them. See the [relationship diagram](RESEARCH_ENGINE.md).

## Stage 7 reliability persistence

V12 adds cache generation rows, an expiring rate-limit fallback, the outbox, private notification intents, processed-event keys, subscriber failure metadata, and replay audit. The outbox has filtered indexes for pending, abandoned and published work. The aggregate and routing index supports existing-job and legacy preauthorization lookups. Dataset jobs gain a lease, claim token and attempt counter. Old upload candidates have a separate cleanup list. See [outbox details](TRANSACTIONAL_OUTBOX.md).
# Two-service database ownership

```mermaid
flowchart LR
  OAuth[OAuth Service] --> Auth[(MySQL users, clients, grants, identity audit and outbox)]
  Core[Core Service] --> Clinical[(PostgreSQL identity projection, profiles, clinical and research data)]
  OAuth --> Rabbit[RabbitMQ identity events] --> Core
```

The existing PostgreSQL `users.id` foreign-key target becomes the versioned identity projection. V13 permits null password hashes for new projected users. Legacy hashes and grants remain in the original database pending approved cleanup. MySQL contains authoritative account credentials and authorization state. Core and OAuth have separate connection settings and private database networks. See [database migration](DATABASE_MIGRATION.md).
