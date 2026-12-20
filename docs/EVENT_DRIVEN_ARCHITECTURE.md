
# Stage 7 event-driven architecture

```mermaid
flowchart LR
  Web[React workspace] --> API[Spring modular monolith]
  API --> DB[(PostgreSQL)]
  API --> Cache[(Redis)]
  DB --> Relay[Outbox publisher]
  Relay --> Rabbit[(RabbitMQ)]
  Rabbit --> Notice[Notification consumer]
  Rabbit --> Research[Research dataset consumer]
  Rabbit --> Insurance[Simulated preauthorization consumer]
  Notice --> DB
  Insurance --> DB
  Research --> DB
  Research --> Store[(Private MinIO)]
```

Appointment allocation, cancellation, rescheduling and waiting list reservations remain synchronous PostgreSQL operations. Interactive insurance eligibility also remains synchronous. Asynchronous work covers eventual notification display, simulated preauthorization, and research generation. Existing medical and research authorization and critical audits continue to use PostgreSQL.

```mermaid
sequenceDiagram
  participant C as Research consumer
  participant DB as PostgreSQL
  participant S as Private MinIO
  C->>DB: Claim durable dataset job with token and lease
  C->>DB: Read approved revision and active contributors
  C->>S: Write aggregate candidate outside transaction
  C->>DB: Check claim, project, contributors and privacy before publication
  DB-->>C: Commit release, or retain failure
  C->>DB: Mark completed delivery
```

Duplicate dataset deliveries encounter a durable claim or completed job. Expired claims may be recovered for up to three processing attempts. A replacement attempt writes a different object key, and a stale worker cannot commit against the new lease. Interrupted objects are scheduled for cleanup. Consent withdrawal still invalidates datasets in the same transaction as the withdrawal and denies later requests without waiting for events.

```mermaid
flowchart TD
  Failure[Redis or RabbitMQ unavailable] --> Cache[Read PostgreSQL for eligible reference requests]
  Failure --> DB[Keep eligible transactions and outbox rows durable]
  DB --> Recovery[Retry when broker recovers]
  Recovery --> Consumer[Consume with authorization and deduplication]
```

See [cache policy](CACHING_ARCHITECTURE.md), [outbox](TRANSACTIONAL_OUTBOX.md), [topology](RABBITMQ_TOPOLOGY.md), and [recovery](RETRY_AND_DLQ.md).
