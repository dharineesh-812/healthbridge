# HealthBridge architecture

## Product scope

HealthBridge currently supports identity, verified provider discovery, preference matching, consultation appointments, simulated multi-provider insurance eligibility, patient-managed medical records, and consent-governed synthetic research aggregates.

## Architecture and stack

The backend has two independent Spring Boot deployables. OAuth Service owns MySQL identity and authorization data, while Core Service owns PostgreSQL healthcare data. The compatibility profile retains the earlier PostgreSQL-backed identity implementation for controlled rollback. Java packages organize code by feature. Controllers translate HTTP requests and return DTOs. Services enforce rules and own transaction boundaries. Repositories handle persistence. Features interact through their service interfaces where coordination is needed and avoid circular dependencies.

| Area | Technology |
| --- | --- |
| Foundation | Java 21, Spring Boot 4.0.11, Spring Web, Actuator, Spring JDBC, Maven Wrapper |
| Database | PostgreSQL 17, MySQL 8.4, JDBC drivers, Flyway |
| Identity and API documentation | Spring Security, BCrypt, JWT, Spring Data JPA, Hibernate schema validation, Jakarta Bean Validation, Springdoc OpenAPI |
| Frontend foundation | React, TypeScript, Vite, Tailwind CSS, React Router, Axios, TanStack Query |
| Development and verification | Docker Compose, Git, JUnit 5, Mockito, Testcontainers with PostgreSQL, Postman |
| Infrastructure | Redis reference caching, RabbitMQ for asynchronous processing, MinIO-compatible object storage |

The release baseline is Spring Boot 4.0.11 on Java 21 with Spring Framework 7.0.12. The supported major version resolves the previously reported Spring WebMVC advisories. The Jackson 2 compatibility module preserves the current JSON contract in Core Service. [Spring Boot migration guide](https://github.com/spring-projects/spring-boot/wiki/Spring-Boot-4.0-Migration-Guide)

The release object store uses Silo, a maintained MinIO-compatible S3 server. The existing storage abstraction, SDK and private-bucket access rules are retained. [Storage recovery and configuration](OBJECT_STORAGE.md)

The browser router loads the public, directory and authenticated workspaces independently. The authenticated workspace resolves the session, selects the role-specific route and navigation, and loads feature pages on demand. TanStack Query coordinates API state and invalidation. Shared UI primitives define status, focus and interaction behavior. Feature modules own forms, request data and mutations, and Spring enforces resource authorization. See the [frontend design system](FRONTEND_DESIGN_SYSTEM.md).

## Project layout

```text
healthbridge/
  AGENTS.md
  README.md
  docs/
  frontend/
  backend/
    pom.xml
    .mvn/wrapper/maven-wrapper.properties
    mvnw
    mvnw.cmd
    oauth-service/
      pom.xml
      Dockerfile
      src/main/
      src/test/
    core-service/
      pom.xml
      Dockerfile
      src/main/
      src/test/
  infrastructure/
    docker/
    migration/
    nginx/
  scripts/
    verification/
  docker-compose.yml
  .env.example
  .gitignore
```

The package documentation files reserve the feature boundaries. Add layer-specific subpackages when a feature has code for that layer. Actuator exposes the foundation endpoint under `/api/v1` and uses the configured data source to report PostgreSQL health. Flyway applies versioned migrations during application startup. Docker Compose runs PostgreSQL and the backend runs on the host during local development.

```mermaid
flowchart LR
    Browser["React landing and status"] -->|"/api/v1/health"| Proxy["Vite proxy in development"]
    Proxy --> Spring["Spring Boot Actuator"]
    Spring --> Database[("PostgreSQL")]
    Flyway["Flyway on startup"] --> Database
```

## Identity schema

Flyway V2 establishes the identity tables. See the migration for exact column names and constraints.

| Table | Proposed columns and constraints |
| --- | --- |
| `users` | UUID `id`, unique normalized `email`, `password_hash`, `role`, `status`, `created_at`, `updated_at` |
| `patient_profiles` | UUID `id`, unique `user_id` FK, `full_name`, `date_of_birth`, `phone`, `city` |
| `doctor_profiles` | UUID `id`, unique `user_id` FK, `full_name`, `specialization`, unique `registration_number`, `experience_years`, `verification_status` |
| `researcher_profiles` | UUID `id`, unique `user_id` FK, `full_name`, `institution`, `research_domain`, `verification_status` |
| `refresh_tokens` | UUID `id`, `user_id` FK, unique `token_hash`, `expires_at`, `revoked`, `created_at`. Index `user_id` for account-level revocation and `expires_at` for cleanup. |

Foreign keys point to `users.id`. Role, status, and verification values use database checks. Store timestamps with time zone. Register a user and their profile in one transaction. Rely on the unique email constraint for concurrent registrations. Validate the resulting schema with Hibernate once JPA is added.

## Stage 1 implementation plan

1. Foundation. Define the project layout, pin Maven and Java, configure PostgreSQL and Flyway, and expose the health endpoint. Build the JAR, start the database and backend, check HTTP status and response, and confirm Flyway recorded the migration.
2. Persistence and registration. Add versioned migrations, entities, and repositories. Implement role-specific registration with transactional profile creation, email normalization and uniqueness, strong password validation, and BCrypt hashing.
3. Authentication and authorization. Implement login, current user, refresh, and logout. Issue short-lived access tokens and rotate securely generated, hashed refresh tokens in a transaction. Enforce role, account state, and resource ownership. Provision administrators through a restricted operational process.
4. Profiles and administration. Add self-service profiles, paginated user and verification lists, doctor and researcher approval or rejection, and account status updates. Audit administrator actions. Return standardized errors for validation, duplicate email, credentials, access, and missing resources. Publish the API through Springdoc.
5. Backend verification. Cover registration success, duplicate and concurrent email registration, invalid input, profile transaction rollback, login success and failure, expired and invalid JWTs, refresh rotation and revocation, unauthenticated and incorrect-role access, ownership, pending accounts, and administrator approvals.
6. Frontend and integration. Build the landing page, role selection, login, three registration forms, four dashboards, profile settings, verification pending, and unauthorized and not-found screens. Connect forms and dashboards to the APIs. Include protected routes, role-based navigation, validation, loading and empty states, errors, and logout. Use white surfaces, navy text, and teal or emerald accents. Mark planned workflows as Coming Soon. Verify the complete flows and update the Windows setup guide.

The server derives permitted roles from the registration route. Public roles are `PATIENT`, `DOCTOR`, and `RESEARCHER`. Doctors and researchers start with restricted privileges pending administrator approval. Browser clients keep access tokens in memory and send refresh tokens through Secure, HttpOnly cookies in production. Configure SameSite, CORS, and CSRF for the deployed origins. DTOs allowlist accepted fields, and standard parameterized persistence protects SQL input. Use synthetic development data.

| Area | Versioned API plan |
| --- | --- |
| Foundation | `GET /api/v1/health` |
| Identity | `POST /api/v1/auth/register/{patient,doctor,researcher}`, `POST /api/v1/auth/{login,refresh,logout}`, `GET /api/v1/auth/me` |
| Profiles | `GET` and `PUT /api/v1/{patients,doctors,researchers}/me` |
| Administration | `GET /api/v1/admin/{users,verifications}`, `PATCH /api/v1/admin/{doctors,researchers}/{id}/verification`, `PATCH /api/v1/admin/users/{id}/status` |

## Stage 2 implementation plan

1. Complete Stage 1 identity. Verify role and ownership checks, persisted doctor profiles, administrator approval, security regression tests, and the necessary frontend account flows.
2. Add the hospital and specialization modules. Migrate forward with Flyway, seed the specialization catalog, and gate hospital management behind administrator permissions. Keep synthetic provider data in a development-only profile.
3. Extend doctor profiles and introduce explicit affiliations. Backfill existing specializations, require verified affiliations for discovery, and audit changes to credentials and verification.
4. Add planned schedules and exceptions. Serialize a doctor's writes with a database lock and reject conflicting windows across hospitals. Use IANA time zones and define how dates, recurring windows, and exception intervals affect discovery.
5. Add provider search. Compose database queries with a single affiliation predicate for hospital, city, fee, mode, and availability. Use bounded pagination, deterministic sorting, and batch loading for card details.
6. Add requirement matching. Keep symptom text transient, evaluate required constraints before ranking, and generate explanations from the scored affiliation. See [the matching design](DOCTOR_MATCHING.md).
7. Connect discovery, details, matching, and role dashboards to their real endpoints. Add loading, empty, validation, and error states. Confirm visibility, ownership, concurrency, ranking, accessibility, and search behavior with automated tests and PostgreSQL Testcontainers.

See [database design](DATABASE.md) and the [API contract](API.md) for current and planned interfaces.

## Stage 3 appointment orchestration

The appointment feature owns publication of consultation slots, booking and lifecycle operations, slot-specific waiting lists, and in-app notifications. It reads the Stage 2 verified affiliation view and recurring schedules, then rechecks eligibility under database locks when mutating a slot. The same transaction updates the booking, slot status, history, and notifications. PostgreSQL exclusion constraints enforce doctor and patient non-overlap. The React portal exposes patient booking, doctor operations, and administrator reporting through the versioned REST API. See the [appointment engine](APPOINTMENT_ENGINE.md) for the lock order, lifecycle and verification.

## Stage 4 simulated insurance

The insurance module owns policy registration, adapter dispatch, normalization, coverage strategies, preauthorization and administrator configuration. It reads discovery's verified affiliation and fee and persists a reusable comparison snapshot in PostgreSQL. Appointment orchestration calls a narrow insurance service inside the booking transaction to validate and attach a previously computed estimate. Spring's bounded worker pool and loopback HTTP simulator support concurrent fictional providers. See [the insurance engine](INSURANCE_ENGINE.md) for contracts and sequence diagrams.

## Stage 5 medical records

The medical records module owns immutable versions, document metadata and appointment-linked clinical records. MinIO stores document objects in a private dedicated bucket. Short PostgreSQL transactions protect metadata and authorization while transfers and scanning run outside transactions. A grant pins the patient-selected version and a document availability cutoff. Role-based administration exposes operational counts and category configuration. See [medical records architecture](MEDICAL_RECORDS.md) and [object storage recovery](OBJECT_STORAGE.md).

## Stage 6 consent-based research

The research feature owns versioned proposals, educational review, consent and protected releases. It reads a typed adult synthetic cohort and publishes fixed count bands. A bounded Spring scheduler claims PostgreSQL jobs. Project locks coordinate revisions, consent withdrawal, final publication and download authorization. Private MinIO stores the resulting aggregate, and PostgreSQL preserves scope, job state, audit and consent provenance. See [research architecture](RESEARCH_ENGINE.md).

## Stage 7 performance and reliability

Redis caches selected reference responses and rate-limit counters. Committed PostgreSQL generations coordinate reference invalidation across application instances. PostgreSQL also owns the transactional outbox, processing leases, and event deduplication. RabbitMQ delivers asynchronous notifications, simulated preauthorization, and research jobs. The existing domain transactions still enforce appointments, medical access, and research consent. See the [Stage 7 architecture](EVENT_DRIVEN_ARCHITECTURE.md) and [administrator operations](OBSERVABILITY.md).

## Stage 8 release architecture

```mermaid
flowchart LR
  Visitor --> TLS[Caddy and HTTPS]
  TLS --> Edge[Nginx static SPA and API ingress]
  Edge --> API[Spring Boot modular monolith]
  API --> Identity[Identity and protected workspaces]
  API --> Booking[Discovery, appointments and insurance]
  API --> Records[Medical records and research]
  Identity --> DB[(PostgreSQL)]
  Booking --> DB
  Records --> DB
  API --> Cache[(Redis)]
  Records --> Storage[(Private MinIO)]
  DB --> Outbox[Outbox publisher]
  Outbox --> Broker[(RabbitMQ)]
  Broker --> Consumers[Consumers in the same Spring process]
```

The release Compose file separates ingress, API, and data networks. Only the optional TLS entry point serves public traffic after approval. The same-origin Nginx ingress routes `/api` to Spring Boot. The loopback preview uses a distinct Compose project and named volumes. See [release setup](DEPLOYMENT.md), [security controls](SECURITY.md), and [recovery runbook](OPERATIONS_RUNBOOK.md).

## Project roadmap notes

| Stage | Deliverables and key integrity checks |
| --- | --- |
| 8. Deployment | Production deployment and pipeline work follows local Stage 7 verification. |

Add notification delivery and asynchronous event handling when features need reliable background work. Introduce infrastructure as those requirements become concrete.
# Two-service architecture candidate

The current transformation introduces an OAuth Service with MySQL and a Core Service with PostgreSQL. The module boundaries and PostgreSQL healthcare workflows in the original architecture below remain relevant to Core. See [service boundaries and migration order](MICROSERVICES_ARCHITECTURE.md) and [authentication workflow](OAUTH2_SECURITY.md).
