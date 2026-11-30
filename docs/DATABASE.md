# HealthBridge database

## Current schema

The Spring Boot app connects to PostgreSQL and Flyway records `V1__initialize_flyway.sql` in `flyway_schema_history`. The [identity schema](ARCHITECTURE.md#proposed-identity-schema) is the next migration dependency. Once a migration has been applied, add a new version for subsequent schema changes.

## Planned discovery schema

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
| `doctor_schedule_exceptions` | Schedule and an ordered window of unavailable time. Validate date ranges and resolve exceptions when evaluating planned availability. |
| `specialization_keywords` | Normalized term and specialization with uniqueness for each pair. The same term can suggest multiple specializations. |

Use UUID keys, explicit status values, foreign keys, and timestamps with time zone for lifecycle events. Serialize schedule writes on the doctor profile row before checking overlap across affiliations. Validate cross-time-zone and daylight-saving behavior before publishing recurring availability. Index foreign keys, common visibility and city filters, specialization lookup, and schedule day. Evaluate PostgreSQL full-text or trigram indexes for name search against measured queries.
