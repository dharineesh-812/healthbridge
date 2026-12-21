# HealthBridge development guide

HealthBridge is a healthcare coordination platform for patients, doctors, hospitals, insurance providers, researchers, and administrators. The two-service candidate separates identity and authorization in the MySQL-backed OAuth Service from the PostgreSQL-backed healthcare modules in Core Service. The previous modular monolith remains the verified rollback baseline. See [the transformation architecture](docs/MICROSERVICES_ARCHITECTURE.md) and [the architecture and development plan](docs/ARCHITECTURE.md) for boundaries and acceptance checks.

## Current milestone

The Spring Boot and React app includes Stage 1 identity, Stage 2 provider discovery, Stage 3 appointment orchestration, Stage 4 simulated insurance, Stage 5 medical records, and Stage 6 consent-based research. Use [PROJECT_STATUS.md](docs/PROJECT_STATUS.md) for verification evidence and [RESEARCH_ENGINE.md](docs/RESEARCH_ENGINE.md) for research rules. The [appointment engine](docs/APPOINTMENT_ENGINE.md), [insurance engine](docs/INSURANCE_ENGINE.md), and [medical records](docs/MEDICAL_RECORDS.md) document earlier stages.

## Development stages

1. Stage 1 foundation. Build and run the backend, verify the PostgreSQL connection and Flyway migration, and document the health API.
2. Stage 1 identity and profiles. Add Spring Security, JWT and refresh-token rotation, Spring Data JPA with Hibernate validation, Jakarta Bean Validation, and Springdoc OpenAPI. Use JUnit 5, Mockito, and PostgreSQL Testcontainers for coverage.
3. Stage 1 frontend. The landing, authentication, dashboards, verification, and profile flows use React, TypeScript, Vite, Tailwind CSS, Axios, and TanStack Query.
4. Stage 2 discovery. Add verified doctors and hospitals, provider matching, and planned recurring consultation schedules.
5. Stage 3 appointments. Add transactional booking, cancellation, and rescheduling.
6. Stage 4 insurance. Add eligibility verification through provider adapters.
7. Stage 5 medical records and consent. Add secure records, patient consent, and access auditing.
8. Stage 6 research. Add consent-governed de-identified datasets and disease analytics.

Add notifications, asynchronous events, and operational audit coverage where features require them. Introduce Redis, RabbitMQ, and MinIO when a concrete feature calls for caching, messaging, or object storage.

## Working conventions

- Keep Java services and the Maven reactor under `backend/`, React under `frontend/`, infrastructure assets under `infrastructure/`, and launch and verification scripts under `scripts/`. Run backend Maven commands from the root with `backend/mvnw.cmd -f backend/pom.xml` on Windows or `bash backend/mvnw -f backend/pom.xml` on Unix.
- Organize code by feature. Within a feature, add controllers, services, repositories, entities, DTOs, and mappers as needed.
- Use constructor injection. Keep business rules and transaction boundaries in services, persistence in repositories, and HTTP request and response models in DTOs. Avoid circular feature dependencies.
- Put schema changes in new versioned Flyway migrations. Keep applied migrations immutable. Enforce important invariants in PostgreSQL as well as in Java.
- Enforce roles, account status, and resource ownership on the server. Keep credentials, hashes, tokens, and sensitive records out of API responses and logs.
- Use environment configuration for secrets and synthetic data for development and tests. Follow the local setup in [README.md](README.md).
- Use isolated PostgreSQL Testcontainers for integration and concurrency tests. Preserve the appointment lock order when adding writes through discovery or identity.
- Connect frontend features to implemented APIs. Keep planned features clearly labeled. Stage 4 fictional insurers and estimates must be clearly labeled as simulated and use development fixtures.
- Use the [frontend design system](docs/FRONTEND_DESIGN_SYSTEM.md) for shared components and responsive conventions. Keep feature-specific data and mutations in the feature, and check keyboard access and narrow layouts when changing a workflow.
- Finish insurer communication before entering the booking transaction. Validate selected insurance against the authenticated patient, consultation and current database revisions inside the existing lock order.
- Keep file transfer and scanning outside database transactions. Use the private storage abstraction, version clinical changes and authorize downloads against the record, document and current grant. Use isolated MinIO buckets in storage tests and synthetic data in development.
- Keep research aggregate-only and restricted to explicitly identified synthetic participants. Lock the project before changing consent, project status, or dataset publication. Revalidate authorization immediately before each release or download and keep contributor membership private.
- Cache only reference reads. Keep authorization, appointment consistency and eligibility snapshot validation in PostgreSQL.
- Enqueue event intents inside the domain transaction. Publish outside database locks, acknowledge only after durable processing, and recheck current business state before replay.
