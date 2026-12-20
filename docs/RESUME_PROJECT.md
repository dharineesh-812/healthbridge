# HealthBridge | Healthcare coordination platform

Built a modular web application for provider discovery, appointment orchestration, simulated insurance, private medical records, and consent-based research.

**Stack** · Java 21, Spring Boot, Spring Security, PostgreSQL, Flyway, Redis, RabbitMQ, MinIO, React, TypeScript, Docker.

- Enforced concurrency-safe appointment booking with PostgreSQL row locks, unique constraints, and idempotency. Verified a single confirmed booking across 100 competing requests for one slot.
- Built a simulated multi-provider insurance adapter layer and validated eligibility snapshots against the patient, consultation and provider revisions during booking.
- Designed grant-scoped medical record access and an aggregate research release pipeline with immediate consent withdrawal and export invalidation.
- Implemented Redis cache invalidation and RabbitMQ delivery using a transactional outbox, durable consumer deduplication, bounded retries, and audited replay.
- Added Testcontainers and browser regression suites covering concurrency, partial infrastructure failure, private file access, and research privacy.

[HealthBridge repository](https://github.com/dharineesh-812/healthbridge). Portfolio release evidence lives in [project status](PROJECT_STATUS.md).
