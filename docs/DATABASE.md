# HealthBridge database

## Current schema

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
