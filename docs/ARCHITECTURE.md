# HealthBridge architecture

## Product scope

HealthBridge currently supports identity, verified provider discovery, preference matching, and consultation appointments. The staged roadmap includes insurance eligibility, medical records, consent, and de-identified analytics.

## Architecture and stack

The backend runs as one Spring Boot deployable with one PostgreSQL database. Java packages organize code by feature. Controllers translate HTTP requests and return DTOs. Services enforce rules and own transaction boundaries. Repositories handle persistence. Features interact through their service interfaces where coordination is needed and avoid circular dependencies.

| Area | Technology |
| --- | --- |
| Foundation | Java 21, Spring Boot 3, Spring Web, Actuator, Spring JDBC, Maven Wrapper |
| Database | PostgreSQL 17, PostgreSQL JDBC driver, Flyway |
| Identity and API documentation | Spring Security, BCrypt, JWT, Spring Data JPA, Hibernate schema validation, Jakarta Bean Validation, Springdoc OpenAPI |
| Frontend foundation | React, TypeScript, Vite, Tailwind CSS, Axios, TanStack Query |
| Planned frontend tooling | shadcn/ui, React Router, React Hook Form, Zod |
| Development and verification | Docker Compose, Git, JUnit 5, Mockito, Testcontainers with PostgreSQL, Postman |
| Later infrastructure | Redis for caching when needed, RabbitMQ for asynchronous processing, MinIO for object storage |

The project pins Spring Boot 3.5.16 for the requested Spring Boot 3 baseline. Spring identifies it as the last open-source release in the 3.5 series. [Spring Boot 3.5.16 release notes](https://spring.io/blog/2026/06/25/spring-boot-3-5-16-available-now/)

## Project layout

```text
healthbridge/
  AGENTS.md
  README.md
  docs/ARCHITECTURE.md
  frontend/
  pom.xml
  .mvn/wrapper/maven-wrapper.properties
  mvnw
  mvnw.cmd
  compose.yaml
  .env.example
  .gitignore
  src/main/java/com/healthbridge/
    HealthBridgeApplication.java
    auth/
    user/
    patient/
    doctor/
    researcher/
    admin/
    common/
    config/
  src/main/resources/
    application.yml
    db/migration/V1__initialize_flyway.sql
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

## Future stages

| Stage | Deliverables and key integrity checks |
| --- | --- |
| 4. Insurance | Verify eligibility when a patient selects a doctor or hospital. Use provider adapters behind a consistent eligibility interface. Define timeouts and explicit outcomes for unavailable providers. |
| 5. Medical records and consent | Store protected records and account for access in audit logs. Record patient consent for approved research and enforce scope and revocation. |
| 6. Research and analytics | Build de-identified datasets governed by consent and provide disease analytics. Audit dataset access and exports. |

Add notification delivery and asynchronous event handling when features need reliable background work. Introduce infrastructure as those requirements become concrete.
