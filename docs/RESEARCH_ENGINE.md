
# Stage 6 research engine

Verified researchers create versioned proposals. Administrators record an educational review and can narrow categories and export. Approved projects can recruit eligible adult synthetic participants. Patients control individual participation and see receipts and related events. Research consumes only protected aggregates.

```mermaid
flowchart LR
  UI[Researcher, patient and administrator workspaces] --> API[Research API]
  API --> Authorization[Research authorization]
  API --> Proposal[Proposals and reviews]
  API --> Consent[Recruitment and consent]
  Consent --> Cohort[Adult synthetic cohort]
  API --> Aggregate[Dataset metadata and analytics]
  Worker[Bounded scheduled worker] --> Aggregate
  Worker --> Cohort
  Worker --> Privacy[Fixed aggregate privacy rules]
  Worker --> MinIO[(Private MinIO)]
  Proposal --> Pg[(PostgreSQL)]
  Consent --> Pg
  Aggregate --> Pg
  API --> Audit[Append-only application audit]
  Consent --> Notices[In-app notifications]
  Audit --> Pg
```

## Proposal and approval

Draft submissions enter the administrator queue. An administrator may approve, reject, or request changes with a reason. Approval begins the approved study period. Starting recruitment activates it. Completion, cancellation, suspension, and expiration close access. A material revision creates a new draft and ends access under the previous version. Existing review notes and versions remain available.

```mermaid
sequenceDiagram
  participant R as Verified researcher
  participant P as Project service
  participant A as Administrator
  R->>P: Save versioned draft
  R->>P: Submit expected version
  P-->>A: In-app notice
  A->>P: Record decision and approved subset
  P->>P: Lock project, verify version and append review
  P-->>R: In-app decision notice
```

The cohort takes optional adult age bounds and one controlled fixture region. It does not analyze note or prescription text. Condition categories are unavailable because the clinical schema has no curated structured diagnosis taxonomy. The API publishes fixed bands and suppresses values below the configured minimum. It has no researcher-supplied SQL, labels, or individual records.

## Configuration

| Setting | Default |
| --- | --- |
| `healthbridge.research.minimum-cohort` | 10, with a minimum accepted value of 10 |
| `healthbridge.research.request-days` | 14 days, bounded to 1–30 |
| `healthbridge.research.recruitment-limit` | 250 patients per version, bounded to 1–1,000 |
| `healthbridge.research.export-limit` | 20 download tickets per researcher per day, bounded to 1–100 |
| `healthbridge.research.worker-delay-ms` | 2,000 ms between worker polls |
| `healthbridge.research.cleanup-delay-ms` | 60,000 ms between retention passes |

The development seeder requires both the `dev` Spring profile and `HEALTHBRIDGE_RESEARCH_DEV_SEED=true`. Set a unique local password with `HEALTHBRIDGE_RESEARCH_DEMO_PASSWORD`. Production authorization still limits the cohort to explicitly registered synthetic patients.

```mermaid
erDiagram
  RESEARCH_PROJECTS ||--o{ RESEARCH_PROJECT_VERSIONS : versions
  RESEARCH_PROJECT_VERSIONS ||--o{ RESEARCH_REVIEWS : decisions
  RESEARCH_PROJECT_VERSIONS ||--o{ RESEARCH_CONSENT_REQUESTS : invitations
  RESEARCH_SYNTHETIC_PARTICIPANTS ||--o{ RESEARCH_CONSENT_REQUESTS : eligible
  RESEARCH_CONSENT_REQUESTS ||--o| RESEARCH_CONSENTS : decision
  RESEARCH_PROJECT_VERSIONS ||--o{ RESEARCH_DATASETS : generates
  RESEARCH_DATASETS ||--|| RESEARCH_DATASET_JOBS : tracks
  RESEARCH_DATASETS ||--o{ RESEARCH_DATASET_MEMBERS : provenance
  RESEARCH_CONSENTS ||--o{ RESEARCH_DATASET_MEMBERS : authorizes
  RESEARCH_DATASETS ||--o{ RESEARCH_EXPORTS : allows
```

See [consent decisions](CONSENT_MANAGEMENT.md), [privacy rules](DATA_PRIVACY.md), [datasets](RESEARCH_DATASETS.md) and [API paths](API.md).
