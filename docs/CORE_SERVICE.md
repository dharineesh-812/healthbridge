# Core Service

The independent `core-service` Spring Boot application on port 8082 uses the `split-core` profile and owns the existing healthcare schemas in PostgreSQL. It also uses Redis for reference caching, RabbitMQ for reliable events, and private S3-compatible storage. The existing healthcare controllers and transactional services were moved into this module.

Core validates signed access tokens and checks the projected identity UUID, version, status and role in PostgreSQL. Patient, doctor and researcher profiles are created after registration and synchronized identity availability. Medical and research authorization rules continue to use current clinical grants and consent.

```mermaid
sequenceDiagram
    Patient->>Core: Book slot with access token
    Core->>Core: Validate JWT and current identity
    Core->>Core: Verify selected insurance snapshot
    Core->>PostgreSQL: Lock resources in existing order
    Core->>PostgreSQL: Commit appointment and outbox intent
    Core-->>Patient: Booking response
    Core->>RabbitMQ: Publish durable event after commit
```

Health is exposed by `/api/v1/health/liveness` and `/api/v1/health/readiness`. The legacy profile remains available during migration rehearsal.
