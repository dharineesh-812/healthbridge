# HealthBridge two-service transformation

## Migration baseline

The verified Stage 8 monolith remains the rollback baseline while the two-service candidate is developed. The current PostgreSQL `users` row is referenced by profiles, appointments, insurance, record access, consent, notifications and audit records. Its role and status are checked in transactional business queries. The original migrations and their constraints must be preserved through the cutover. Authentication hashes and refresh grants must move to MySQL, while the same stable UUID and a versioned identity projection preserve the Core references.

The supplied reference ZIP was inspected as a conceptual example of two Spring applications with a bearer-token boundary. Its custom shared-secret JWT and database configuration are excluded from HealthBridge's implementation.

## Service boundary and migration order

```mermaid
flowchart LR
    Browser[React browser] --> Edge[Existing reverse proxy]
    Edge --> OAuth[OAuth Service]
    Edge --> Core[Core Service]
    OAuth --> MySQL[(MySQL identity)]
    OAuth --> Broker[RabbitMQ identity events]
    Broker --> Core
    Core --> PostgreSQL[(PostgreSQL clinical data and identity projection)]
    Core --> Redis[(Redis)]
    Core --> Store[(Private S3 storage)]
    OAuth -. Public signing keys .-> Core
```

1. Introduce an independently executable OAuth Service with MySQL Flyway migrations, persistent authorization-server state and asymmetric signing keys.
2. Rehearse lossless identity migration, retaining UUIDs and BCrypt hashes. Keep legacy PostgreSQL identity data and grants until the approved cutover.
3. Adapt Core to verify signed access tokens locally and apply identity events transactionally. Keep healthcare authorization and profile verification in Core.
4. Integrate browser authorization code with PKCE and a same-origin session flow. Route both services through the existing frontend proxy.
5. Re-run the complete business, privacy, concurrency, migration, security, fault and release verification gates before replacing the existing deployment.

This document records the design and progress of the transformation. See [project status](PROJECT_STATUS.md) for actual implementation and verification evidence.

| Service | Owned database | Local rehearsal |
| --- | --- | --- |
| OAuth | MySQL 8.4.13 | HTTP 8081, database 3307 |
| Core | PostgreSQL 17.12 | HTTP 8082, database 15432 |
| React edge | None | HTTP 5173 |

The application source is split into `backend/oauth-service/`, `backend/core-service/` and the existing `frontend/`. Maven builds each service independently. Post-cutover credential removal remains approval-gated. See [OAuth Service](OAUTH_SERVICE.md), [Core Service](CORE_SERVICE.md), [security](OAUTH2_SECURITY.md), [identity events](IDENTITY_EVENTS.md), [inter-service communication](INTER_SERVICE_COMMUNICATION.md), [failure recovery](FAILURE_RECOVERY.md) and [database migration](DATABASE_MIGRATION.md).
