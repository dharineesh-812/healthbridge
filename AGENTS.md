# HealthBridge development guide

HealthBridge is a healthcare coordination platform for patients, doctors, hospitals, insurance providers, researchers, and administrators. The backend is a modular monolith. See [the architecture and development plan](docs/ARCHITECTURE.md) for module boundaries, the proposed data model, planned APIs, and milestone acceptance checks.

## Current milestone

The Spring Boot and React app includes Stage 1 identity, Stage 2 provider discovery, and Stage 3 appointment orchestration. Use [PROJECT_STATUS.md](docs/PROJECT_STATUS.md) for verification evidence and [APPOINTMENT_ENGINE.md](docs/APPOINTMENT_ENGINE.md) for locking, scheduling, and appointment lifecycle rules.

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

- Organize code by feature. Within a feature, add controllers, services, repositories, entities, DTOs, and mappers as needed.
- Use constructor injection. Keep business rules and transaction boundaries in services, persistence in repositories, and HTTP request and response models in DTOs. Avoid circular feature dependencies.
- Put schema changes in new versioned Flyway migrations. Keep applied migrations immutable. Enforce important invariants in PostgreSQL as well as in Java.
- Enforce roles, account status, and resource ownership on the server. Keep credentials, hashes, tokens, and sensitive records out of API responses and logs.
- Use environment configuration for secrets and synthetic data for development and tests. Follow the local setup in [README.md](README.md).
- Use isolated PostgreSQL Testcontainers for integration and concurrency tests. Preserve the appointment lock order when adding writes through discovery or identity.
- Connect frontend features to implemented APIs. Keep planned features clearly labeled and avoid simulated providers or results in the public app.
