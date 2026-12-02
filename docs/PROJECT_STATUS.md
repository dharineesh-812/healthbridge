# HealthBridge project status

## Stage 1 verification

| Feature | Implementation status | Verification evidence | Required action |
| --- | --- | --- | --- |
| Foundation and identity schema | VERIFIED | PostgreSQL accepted Flyway migrations. The live direct and proxied health endpoints returned `UP`. Identity integration tests use the migrated PostgreSQL schema. | Re-run `mvnw.cmd verify` after schema or identity changes. |
| Patient, doctor and researcher registration | VERIFIED | The identity Testcontainers suite and Chrome workflow exercise all three roles and persisted profiles. Password storage uses BCrypt. | None. |
| Administrator provisioning and professional verification | VERIFIED | The provisioned local administrator signed in and approved synthetic professional accounts in Chrome. Integration tests cover the verification and authorization rules. | Supply private administrator credentials through the environment in each deployment. |
| Login, refresh rotation, logout and `GET /auth/me` | VERIFIED | Identity tests cover JWT issuance, rotation, revocation, unauthorized access and ownership. Chrome signs in, restores the session and signs out. The appointment browser fixture reads `/auth/me` for the correct doctor's identity. | None. |
| Profile edits, route protection and role dashboards | VERIFIED | The identity Chrome workflow edits profiles, verifies all four dashboards and redirects an unauthenticated visitor. | None. |

## Stage 2 verification

| Feature | Implementation status | Verification evidence | Required action |
| --- | --- | --- | --- |
| Hospitals, specialization catalog and affiliations | VERIFIED | Flyway creates the catalog, link tables, unique affiliation key and directory indexes. Provider administration writes to PostgreSQL. Chrome exercised hospital and affiliation creation, approval and public visibility. | None. |
| Doctor professional profile | VERIFIED | Profile pages and APIs persist registration, experience, biography, languages, qualifications and catalog relationships. Qualification changes reopen professional verification. Public doctor details read the verified affiliation and qualifications. | None. |
| Recurring windows, time zones, leave and exceptions | VERIFIED | PostgreSQL tests cover leave, cross-affiliation filtering, concurrent schedule overlap and the rolling slot generator. Chrome exercised recurring windows and leave. Schedule and appointment time-zone behavior is documented separately. | None. |
| Provider discovery and details | VERIFIED | The browser exercised doctor search, hospital details and affiliation visibility. PostgreSQL tests assert that filters use one affiliation and that unverified providers are excluded. | None. |
| Requirement matching | VERIFIED | PostgreSQL tests check keyword mapping, mandatory filters and normalized scoring. Chrome displayed a ranked result and an explanation for synthetic requirements. The interface identifies the results as navigation guidance. | None. |

## Stage 3 verification

| Feature | Implementation status | Verification evidence | Required action |
| --- | --- | --- | --- |
| Rolling publication and availability | VERIFIED | PostgreSQL tests cover regeneration, exceptions, blocking and preserved appointments. Unit tests cover full intervals and daylight-saving transitions. The browser reads dates and live slots. | None. |
| Booking, authorization and idempotency | VERIFIED | The 100-patient test produced one HTTP 201, 99 slot conflicts, one active appointment and `BOOKED`. Twelve identical concurrent requests returned the same original response and created one appointment. Tests cover unauthorized and cross-role requests, changed-payload replay and overlapping patient bookings. | None. |
| Cancellation and atomic rescheduling | VERIFIED | PostgreSQL tests cover repeated cancellation, invalid provider release, rollback and a two-request rescheduling race. Chrome booked, moved and cancelled a consultation and saw the original slot become available. | None. |
| Waiting list and notifications | VERIFIED | Tests cover FIFO, ownership, expiration and acceptance contention, transactional notifications and read status. Chrome joined an occupied slot, accepted the offer and marked an in-app notification read. | None. |
| Doctor and administrator appointment operations | VERIFIED | PostgreSQL tests cover state transitions and ownership. Chrome displayed the assigned patient's appointment and exercised hospital/date filters, the administrator's database-backed table and cancellation. | None. |

## Changes made during verification

The existing Stage 1 and Stage 2 working-tree implementations were retained. V5 adds doctor qualifications. V6 adds appointment persistence and schedule retirement. V7 adds doctor-wide leave alongside individual schedule exceptions. The appointment engine consists of slot publication, a transaction service, waiting list processing, queries and REST operations under `com.healthbridge.appointment`. The portal pages live under `frontend/src/appointment` and reuse the existing session client and styles.

## Local verification and follow-up

- On 2 December 2026, Maven `clean verify` passed all 19 tests, including 16 PostgreSQL integration tests and three unit tests. The standalone TypeScript check, React production build, and all 12 Vitest tests passed. All three Chrome workflows passed after restarting the stack. The appointment browser run recorded zero console errors and failed API calls.
- The running PostgreSQL 17.12 database reported successful Flyway versions 1–7 and all 18 requested tables. Live schema inspection confirmed two appointment exclusion constraints and three booking and queue partial unique indexes. Swagger UI returned HTTP 200, and OpenAPI exposed 25 Stage 3 paths.
- Run `mvnw.cmd verify` for backend builds and isolated PostgreSQL tests. Run `npm.cmd run build` and `npm.cmd test` under `frontend` for the React build and unit tests.
- With the configured local app running, execute `node e2e/identity.mjs`, `node e2e/discovery.mjs`, and `node e2e/appointments.mjs` under `frontend`. Tests use synthetic accounts and unique fixtures. Use the locally provisioned administrator from the ignored `.env`.
- The verified development endpoints use frontend port 5173, backend port 8080, and PostgreSQL port 5433. Swagger UI is at `/swagger-ui/index.html` on the backend. Existing startup and shutdown scripts retain the local database volume.
- The code targets Java 21. The verification host used JDK 25.0.4.1 with `--release 21`. See [appointment engine limits and configuration](APPOINTMENT_ENGINE.md#configuration) for publication cadence, currency, video consultations and queue position.
