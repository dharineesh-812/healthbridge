# HealthBridge project status

## Final architecture review

The final review started from clean synchronized `main` at `2a7cae7`. All five CI checks passed on that commit. The application source and database migrations already implement the two-service architecture. The review corrected the default development command to use the split project, added dependency and free-space checks, enforced infrastructure/OAuth/Core/frontend readiness order, and displayed the actual mapped URLs. The rollback launcher remains available with `-Legacy`. Current verification passed frontend lint, 29 Vitest tests and the production build, plus the synthetic HTTPS Chromium authentication and authorization workflow. The targeted cached Maven run passed 3 OAuth and 8 Core appointment integration tests. The fresh 100-patient race produced one booking, 99 conflicts, one active appointment and zero unexpected errors. The final startup and shutdown exercised the existing HTTP preview using cached images and preserved all named volumes. Core downtime, PostgreSQL downtime and storage downtime were individually tested and recovered, with OAuth readiness returning 200 throughout. See the [final architecture report](FINAL_ARCHITECTURE_REPORT.md) for stage classification, checklist, measured results and remaining release gates. New changes require explicit commit/push approval.

## Two-service transformation verification

Milestone 1: inspected the existing verified Stage 8 baseline, SQL user references, current credential/token implementation, frontend session client, service scripts, and the supplied two-service reference ZIP. The candidate will keep the existing data and rollback path. See [migration architecture](MICROSERVICES_ARCHITECTURE.md).

Milestone 2: created an ignored PostgreSQL custom-format backup of the development database and restored it in an isolated disposable container. Source and restored counts matched: 1 administrator, 89 doctors, 249 patients, 37 researchers (376 total, all active), and 12 applied migrations. Original database and volumes remain intact.

Milestones 3–4: independent OAuth module built and started on 8081 with MySQL 8.4.13 at 3307. MySQL Testcontainers verified registration, duplicate registration, public JWKS, authorization code with S256 PKCE, RS256 signature, issuer and audience, refresh rotation and rejection of reused refresh tokens, and suspension invalidation.

Milestones 5–6: independent Core module built and started on 8082 using the restored PostgreSQL 17.12 database at 15432 with 13 validated Flyway migrations. The split resource-server filter chain is enabled. Healthcare regression and live JWT authorization verification are ongoing.

Milestones 7–8: RabbitMQ on 5673 delivered all 376 migrated identity intents. MySQL counted 376 published outbox rows, and PostgreSQL counted 376 users at identity version 1. Initial unroutable events were retained and retried until Core declared its queue. Full outage and poison-event testing is pending.

Milestone 9: the migration utility copied 376 accounts from the restored PostgreSQL database into MySQL. A second execution inserted zero accounts and confirmed all 376 existing accounts matched the source. This preserves UUIDs and BCrypt hashes. The legacy database and refresh grants are retained for rollback.

Milestone 10: the frontend split-mode registration, authorization redirect and Core profile flow compile. Lint, production build and all 29 frontend unit tests passed. Browser and business regression verification is ongoing.

Milestone 11: the split Compose configuration validated, and the candidate service/frontend images built successfully. Dedicated PowerShell startup and shutdown scripts started and stopped an independent preview and preserved its volumes. A hardened HTTP preview passed registration, PKCE login, onboarding, session restoration, token rejection, role and clinical authorization, and logout in Chromium. A local HTTPS preview returned HTTP 200 for both readiness endpoints and OpenID discovery. Chromium passed that same authentication workflow over a validated and pinned local HTTPS certificate, including Secure and HttpOnly browser session cookies.

Milestone 12: the healthcare regression suite in the extracted Core module passed all 55 tests using the legacy compatibility authentication path. Appointment concurrency produced one successful booking, 99 slot conflicts, one active appointment and a `BOOKED` final slot across 100 concurrent requests. Split-authenticated Chromium workflows passed migrated administrator access, provider discovery, appointment booking and waitlists, insurance, clinical record sharing and revocation, research consent and aggregate release/withdrawal, and administrator operations. The OAuth sign-in favicon and proactive access-token renewal corrections resolved the browser regressions. The OAuth integration suite independently passed three MySQL tests covering protocol behavior, durable rate limits and password change. The HTTPS browser flow verified password change and new password login, and the administrator dashboard displayed OAuth, MySQL and identity metrics.

Milestone 13: during a broker outage, registration succeeded and the pending MySQL outbox entry survived. After RabbitMQ restarted, the outbox drained and exactly one Core projection appeared. During an OAuth outage, Core accepted a valid cached-key JWT for ordinary account access, returned HTTP 503 for a sensitive medical request, and recovered after OAuth restarted. A MySQL outage independently changed OAuth readiness to HTTP 503 while Core remained HTTP 200, with recovery to HTTP 200 after restart. Duplicate and stale identity event delivery preserved the newer projection version. A malformed message reached the identity dead-letter queue. The first hardened image scan found four fixable-high RabbitMQ client findings in OAuth and two critical plus 46 fixable-high findings in the upstream MySQL image. OAuth now uses AMQP client 5.34.0, and the MySQL image rebuild succeeded with patched glibc and libxml2 packages, an updated gosu binary and removal of its unused optional administration shell. The final nine-image HTTPS candidate scan returned zero critical and zero fixable-high findings, with one upstream storage high finding lacking a listed fix. All nine running image IDs matched their scan reports. Gitleaks reported no credentials in 1.69 MB of Git-eligible source. HTTP, outbox and RabbitMQ identity correlation was verified through local HTTPS registration and successful Core projection.

Milestone 14: independent CI matrix jobs verify both Java modules, a split image job builds and scans the service stack, and the split HTTP and HTTPS preview flows exercise Chromium. The manual publishing workflow supports commit-tagged split images. The production overlay isolates infrastructure connections and supplies secure cookie, trusted proxy and public issuer settings. Publication and host rollout are approval-gated.

Milestone 15: the final Java reactor passed all 58 tests (three OAuth MySQL tests and 55 Core tests), and the repeat OAuth verify passed including the HTTP correlation assertion. The frontend passed lint, all 29 tests, production build and npm audit with zero findings. The final HTTPS browser run passed patient registration, authentication, onboarding, token and authorization checks, logout, password change and administrator identity operations. GitHub workflow lint and `git diff --check` passed. The full local release evidence and operational limits are recorded in [the two-service release report](TWO_SERVICE_RELEASE_VERIFICATION.md).

**Two-service release baseline:** GitHub main commit `3b7d9b8` passed all five jobs in [CI run 50655915090](https://github.com/dharineesh-812/healthbridge/actions/runs/50655915090). Production data cutover and cloud provisioning await approval. The Stage 8 monolith holds the original rollback data.

## Monorepo restructuring

The repository was moved into `backend/` and `frontend/`, with infrastructure assets under `infrastructure/` and launch and verification scripts under `scripts/`. The Maven reactor, service Dockerfiles, CI paths and Compose build contexts and mounts follow this layout. The root Compose manifest is now `docker-compose.yml` and retains the existing `healthbridge` project name. The split and legacy release overlays retain their project and volume settings. Approved commit `2a7cae7` was pushed to `main` and [CI run 50842294185](https://github.com/dharineesh-812/healthbridge/actions/runs/50842294185) passed all five jobs. GitHub's directory structure, rendered README diagram and three screenshots were verified.

Verification on 21 December 2026 passed the two-module Maven package, three independent OAuth integration tests, ten targeted Core identity and appointment tests, and the frontend lint, 29 unit tests and production build. The 100-request booking race again produced one booking and 99 conflicts. Both relocated backend Docker images built using the existing cache. The base, split HTTPS and legacy release Compose configurations validated. The existing HTTPS preview restarted with 10 MySQL and 10 PostgreSQL identity rows before and after startup. Chromium verified registration, PKCE, profile onboarding, authorization, password change, session restoration, logout and administrator operations. The moved two-service launch and stop scripts passed, and all HealthBridge named volumes matched the pre-test inventory. The compatibility scripts passed PowerShell syntax validation. Actionlint and a redacted Gitleaks candidate scan passed.

## Stage 1 verification

| Feature | Implementation status | Verification evidence | Required action |
| --- | --- | --- | --- |
| Foundation and identity schema | VERIFIED | PostgreSQL accepted Flyway migrations. The live direct and proxied health endpoints returned `UP`. Identity integration tests use the migrated PostgreSQL schema. | Re-run `backend/mvnw.cmd -f backend/pom.xml verify` after schema or identity changes. |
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
- Run `backend/mvnw.cmd -f backend/pom.xml verify` for backend builds and isolated PostgreSQL tests. Run `npm.cmd run build` and `npm.cmd test` under `frontend` for the React build and unit tests.
- With the configured local app running, execute `node e2e/identity.mjs`, `node e2e/discovery.mjs`, and `node e2e/appointments.mjs` under `frontend`. Tests use synthetic accounts and unique fixtures. Use the locally provisioned administrator from the ignored `.env`.
- The verified development endpoints use frontend port 5173, backend port 8080, and PostgreSQL port 5433. Swagger UI is at `/swagger-ui/index.html` on the backend. Existing startup and shutdown scripts retain the local database volume.
- The code targets Java 21. The verification host used JDK 25.0.4.1 with `--release 21`. See [appointment engine limits and configuration](APPOINTMENT_ENGINE.md#configuration) for publication cadence, currency, video consultations and queue position.

## Stage 4 implementation and verification

| Milestones | Current evidence |
| --- | --- |
| 1. Stage 1–3 verification | On 4 December 2026, identity and discovery PostgreSQL suites and the Stage 3 appointment suite passed with Flyway V8. The appointment suite included 100 simultaneous patients competing for one slot and 12 identical idempotent booking requests. All three prior Chrome workflows passed. The development launcher now enables the documented development profile with Spring's profile inclusion property. |
| 2–3. Schema and adapters | Flyway V8 applied on isolated PostgreSQL 17.12 and the running development database. Adapter tests exercise the three different loopback HTTP contracts. |
| 4–7. Policies, verification, calculation and reuse | The insurance PostgreSQL suite passed ownership, duplicate policy protection, primary selection, independent comparisons, timeout and malformed response isolation, plan-specific networks, service exclusions, recommendation, reuse and expiration. |
| 8–9. Preauthorization and appointments | The insurance suite passed simulated approval, rejection and expiration, authorization reuse on an unchanged refreshed quote, atomic appointment association, stale quote rejection, self-pay, idempotent replay, fee-change invalidation on reschedule and history preservation after cancellation. |
| 10–11. Patient and administrator interfaces | Patient policy, discovery comparison, booking, appointment detail and history pages and the administrator configuration and statistics page are connected to the Spring endpoints. |
| 12. Automated checks | Maven `verify` passed 29 tests. TypeScript, the Vite production build and 17 Vitest tests passed. |
| 13. Stage 4 Chrome workflow | Passed on 4 December 2026 against the running stack. Chrome registered four policies, compared eligibility, displayed a timeout alongside successful results, requested simulated preauthorization, booked with insurance, found the snapshot in **My appointments**, booked self-pay at the out-of-network hospital, viewed history and saved provider and coverage-rule configuration as administrator. The passing run recorded zero console errors or failed API requests. |
| 14. Documentation | See the [insurance engine](INSURANCE_ENGINE.md), [API contract](API.md), [database design](DATABASE.md) and [development demo](../README.md#try-simulated-insurance). |

The live database reported Flyway V8 applied successfully, three active fictional providers and both opt-in demo affiliations. Direct and proxied health checks returned `UP`, Swagger UI returned HTTP 200 and live OpenAPI listed 24 insurance paths. Use the configured local administrator credentials for administration. Insurance remains a simulation with no live insurer connections, payments or claims.

## Stage 5 prerequisite verification

| Stage | Feature | Status | Verification evidence | Required action |
| --- | --- | --- | --- | --- |
| 1 | Identity and role permissions | VERIFIED | Fresh PostgreSQL and Chrome regressions passed. | Preserve identity and role checks. |
| 2 | Discovery, affiliations and scheduling | VERIFIED | Fresh PostgreSQL and Chrome regressions passed. | Preserve verified providers and schedules. |
| 3 | Appointment lifecycle, waiting list and concurrency | VERIFIED | Fresh PostgreSQL tests passed, including the 100-patient concurrency regression. Chrome booking, waiting list and notifications passed. | Preserve the existing lock order. |
| 4 | Simulated insurance and booking integration | VERIFIED | V8 and insurance indexes were present in PostgreSQL. The backend passed 29 tests, the frontend passed 17 tests and the four-policy Chrome scenario passed with zero unexpected failures. | Proceed with Stage 5. |
| 5 | Medical records and storage | VERIFIED | The full backend and frontend suites and the Stage 5 Chrome scenario passed on 4 December 2026. | Configure and verify a live scanner and deployment encryption before handling real medical documents. |

### Stage 5 milestones

| Milestones | Current evidence |
| --- | --- |
| 3–4. MinIO and database | The pinned MinIO source image built, local startup provisioned its private bucket, and live PostgreSQL applied V9 and V10. An anonymous request for an existing object returned HTTP 403. The seeded demo contains three available documents and one grant each in active, expired and revoked states. |
| 5–6. Document upload and download | Focused tests used isolated MinIO and verified file bytes, format rejection, storage failure, quarantine, recovery and secure response headers. |
| 7–9. Records and clinical documentation | Focused tests verified record creation and filtering, immutable published versions, expected-version conflicts under concurrency, appointment-backed note publication and structured prescription issuance. |
| 10–12. Access, audit and notifications | Focused tests verified scoped approval, rejection, version and document pinning, expiration, revocation, audited denials and in-app notices. |
| 13–15. Patient, doctor and administrator interfaces | The medical timeline, uploads, clinician workspace and operational dashboard use the Spring APIs. The first browser pass reached finalized records and uncovered an invalid HTML UUID pattern and an ambiguous assertion for repeated version content. Both are corrected. |
| 16–18. Final tests, Chrome and documentation | Maven `verify` passed 39 tests, including 28 integration and 11 unit tests. TypeScript, the Vite production build and all 23 Vitest tests passed. The four prior Chrome workflows passed on the final stack. The Stage 5 Chrome workflow passed document upload and download, filtering, scoped sharing and revocation, consultation notes, prescription issuance, patient timeline, notifications and administrator monitoring. It reported four expected HTTP 404 authorization denials and zero unexpected console errors or failed browser requests. See [medical records](MEDICAL_RECORDS.md), [private storage](OBJECT_STORAGE.md) and [record access control](RECORD_ACCESS_CONTROL.md). |

The live stack uses PostgreSQL 17.12 on port 5433, MinIO on port 9000 with the console on port 9001, Spring Boot on port 8080 and React on port 5173. The Chrome run used the explicit development-only validation bypass. Automated tests exercised clean and unavailable scan outcomes. A live clamd deployment and production HTTPS and encryption remain outside the verified local setup.

## Stage 1–5 frontend refinement

| Milestone | Implementation and evidence |
| --- | --- |
| 1. Audit | Inspected the existing routes and captured five baseline views with synthetic data. |
| 2–4. Shared design, shell and public entry | Added reusable components and design tokens, role-specific workspace navigation, a revised landing page, and registration and sign-in guidance. |
| 5–6. Patient workspace and directory | Added live care summaries, redesigned search and filtering, and consolidated the practitioner and hospital information shown on profile pages. |
| 7–9. Appointments, simulated insurance and records | Added step-based booking and a sticky review summary, improved comparable eligibility and history, and redesigned the timeline, upload feedback and privacy confirmations. The insurance history search uses the existing authenticated patient's result set. |
| 10–12. Operational workspaces and feedback | Refined doctor appointments and clinical editing, administrator operations, researcher profile and verification, notification history and preview, and form feedback. |
| 13–15. Responsive layout, loading and browser review | Added mobile drawers and responsive layouts, split public, directory and workspace features into route chunks, and passed the 192-check Chrome viewport sweep. |
| 16. Regression and documentation | The five Chrome workflows passed. ESLint, TypeScript, the Vite production build and 27 Vitest tests passed. Maven `verify` passed all 39 tests, including the insurance history ownership and search assertions. See the [design system](FRONTEND_DESIGN_SYSTEM.md) and [UI audit](UI_UX_AUDIT.md) for the new patterns and visual evidence. |

The frontend was verified on port 5173. Local records workflows used synthetic documents and the documented development scanning bypass. At the time of the frontend refinement, research analytics had yet to be implemented.

## Stage 6 research and prerequisite verification

| Area | Status | Evidence or remaining check |
| --- | --- | --- |
| Stage 1 identity and verification | VERIFIED | Isolated PostgreSQL and Chrome registration, session handling, profile, ownership and researcher verification regressions passed. |
| Stage 2 verified discovery | VERIFIED | PostgreSQL discovery tests and Chrome affiliation, schedule, leave, matching and search workflows passed. |
| Stage 3 appointment orchestration | VERIFIED | Chrome booking, cancellation, waiting-list and notification workflows passed. The PostgreSQL regression passed the 100-patient race and idempotent replay tests. |
| Stage 4 simulated insurance | VERIFIED | PostgreSQL tests and the Chrome four-policy, preauthorization, self-pay and administration workflow passed. |
| Stage 5 private medical records | VERIFIED | Isolated PostgreSQL and MinIO tests and the final Chrome record workflow passed. Chrome confirmed four deliberate authorization denials. The local browser environment used the documented development-only scanner bypass with synthetic files. |
| Frontend refinement | VERIFIED | Lint, TypeScript, the Vite build, and 28 unit tests passed with the research frontend. The Chrome sweep passed 192 existing route-width checks and verified mobile touch and keyboard controls. |

| Milestones | Implementation |
| --- | --- |
| 1 | Inspected the main branch and preserved the existing Stage 4–5 and frontend working tree. Recorded startup and baseline regression evidence. |
| 2–4 | V11 adds research metadata and constraints. Proposal revisions and administrative review preserve the approved version and categories. |
| 5–8 | Typed cohort selection, one invitation per patient and version, explicit scope selection, withdrawal, expiry and receipt history. |
| 9–12 | Aggregate-only releases, bounded background jobs, private storage, membership-aware invalidation, analytics and controlled CSV export. |
| 13–14 | Verified researcher and ownership checks, consent checks, append-only research audit and in-app notifications. |
| 15–17 | Researcher, patient and administrator workspaces reuse the frontend design system. The synthetic fixture is opt-in. |
| 18–20 | Maven ran 48 passing tests after adding the generation, withdrawal, expiry, suspension and download race cases. The startup build packaged the final app. Chrome passed proposal creation, paginated administrator search, review, recruitment by notification, grant and decline, aggregate analytics, CSV export, withdrawal, denial of the old ticket, regeneration and administrator audit. Five research views passed checks at six viewport widths. See the [research engine](RESEARCH_ENGINE.md), [consent decisions](CONSENT_MANAGEMENT.md), [data privacy](DATA_PRIVACY.md) and [dataset guide](RESEARCH_DATASETS.md). |

The local MinIO application policy now allows the private research object prefix. The Stage 5 scanner bypass was enabled only for synthetic browser fixtures. The discovery browser regression follows provider pagination, and sign-in checks allow for slower concurrent startup.

The local database reported V11, 120 registered synthetic participants and five verified fictional researcher accounts. The local health endpoints reported UP, MinIO reported ready and Swagger returned HTTP 200 with 35 research paths in the OpenAPI catalogue. Chrome reported zero unexpected errors or failed browser requests in the Stage 6 workflow.

Visual evidence includes the [proposal](screenshots/research/proposal-desktop.jpg), [administrator review](screenshots/research/administrator-desktop.jpg), [mobile administration](screenshots/research/administration-mobile.jpg), [mobile consent review](screenshots/research/consent-mobile.jpg), and [aggregate analytics](screenshots/research/analytics-desktop.jpg).

## Stage 7 reliability and performance

| Area | Status | Evidence |
| --- | --- | --- |
| Stage 6 prerequisite | VERIFIED | The baseline Chrome workflow passed consent, private storage, aggregate export, immediate revocation and regeneration before the infrastructure changes. |
| Stage 1 identity | VERIFIED | Chrome passed registration, sign-in, four dashboards, verification, profile changes and logout. |
| Stage 2 discovery | VERIFIED | Chrome passed provider review, visibility, schedules, leave, filters, details and preference matching. |
| Stage 3 booking | VERIFIED | Chrome passed booking, rescheduling, cancellation, FIFO offer acceptance and delivery of notifications. The isolated 100-patient race produced one confirmation and 99 expected conflicts. |
| Stage 4 simulated insurance | VERIFIED | Chrome passed four fictional policies, provider timeout handling, eligibility comparison, asynchronous preauthorization, insured and self-pay bookings, history and administration. |
| Stage 5 records | VERIFIED | Chrome passed private document transfer, clinician requests, revocation, notes, prescription, timeline and audit. Four intentional authorization denials returned HTTP 404. |
| Stage 6 research | VERIFIED | Stage 7 Chrome passed consent grant and decline, broker-backed generation, analytics, aggregate export, immediate withdrawal, denied ticket reuse, regeneration and audit. |
| Redis and rate limiting | VERIFIED | Isolated Redis tests passed key isolation, hit, miss, expiry, transaction rollback, committed invalidation, concurrent cache-fill coalescing, concurrent budgets, fallback enforcement and recovery. Live Chrome observed Redis cache hits and a successful doctor search while Redis was paused. |
| Outbox and RabbitMQ | VERIFIED | Testcontainers verified atomic rollback, confirmed routing, unroutable delivery, concurrent publisher claims, redelivery after dropped acknowledgements, broker restart, duplicate suppression, consumer rollback, bounded retries, dead lettering and authorized replay. A Chrome booking committed during a local RabbitMQ outage. Both pending events published after recovery and the patient saw the confirmation notification. A separate notification survived a full local stack restart. |
| Background job recovery | VERIFIED | The research integration suite recovered an abandoned generation on a new private object key, cleaned up its previous candidate, and retained one completed release. Separate withdrawal, expiry and suspension races blocked in-flight publication. |
| Operations and responsive UI | VERIFIED | The administrator dashboard passed health, role protection and six viewport checks. A wider Chrome sweep passed 192 route-width checks, including keyboard and touch navigation. |
| Final builds and tests | VERIFIED | The backend package and 55 Maven tests passed. Frontend lint, TypeScript, production build and 29 Vitest checks passed. |
| Performance evidence | PARTIALLY_IMPLEMENTED | Doctor and hospital searches have baseline and warm measurements. The other requested workloads have Stage 7 timing samples. Comparable Stage 6 workflow timings were not captured. |

Stage 7 adds V12, loopback-only Redis and RabbitMQ, and the [operations dashboard](OBSERVABILITY.md). System captures are available at [desktop](screenshots/operations/system-1440.jpg) and [mobile](screenshots/operations/system-390.jpg). See the [cache policy](CACHING_ARCHITECTURE.md), [event design](EVENT_DRIVEN_ARCHITECTURE.md), [outbox](TRANSACTIONAL_OUTBOX.md), [broker topology](RABBITMQ_TOPOLOGY.md), [replay guide](RETRY_AND_DLQ.md) and [benchmark results](PERFORMANCE_BENCHMARKS.md).

## Stage 8 release preparation

| Area | Status | Evidence |
| --- | --- | --- |
| Stages 1–7 baseline | VERIFIED | Existing browser, concurrency, privacy, and failure evidence is recorded above. The first Stage 8 full Maven run overlapped development packaging and failed during research class loading. A sequential rerun passed all 55 tests, including the Stage 7 infrastructure cases. |
| Stages 1–7 browser regressions | VERIFIED | Chrome passed identity and profile workflows, live discovery, appointment and waiting-list journeys, simulated insurance, medical access and revocation, aggregate research consent and export, and administrator operations. The booking confirmation remained valid during the live RabbitMQ outage, and both queued events published after broker recovery. |
| MinIO failure and recovery | VERIFIED | In the local Chrome scenario, the patient’s authorized download returned HTTP 503 while MinIO was paused. The revoked clinician still received HTTP 404. The patient retrieved the same synthetic PDF bytes after recovery. |
| Redis fallback and full restart | VERIFIED | Doctor discovery remained available while Redis was paused. A synthetic notification event committed while RabbitMQ was stopped, retained the same event ID across a full development-stack restart, and became visible to its recipient after publication. The writable development app and the isolated HTTPS preview both passed final health checks. |
| Final patched tests | VERIFIED | All 55 Maven tests and 29 Vitest tests passed. The quieter isolated booking race produced one confirmed appointment and 99 expected conflicts. An earlier run under concurrent build and browser load reached the 12-connection pool acquisition timeout. |
| Frontend image removal and refinement | VERIFIED | Removed the consultation illustration and unsupported display typography. Added live landing search, quieter account surfaces, server-side administrator search, and in-app navigation from provider profiles into booking. Chrome passed 198 route-width checks, six targeted axe-core scans, and the mobile keyboard and touch checks. |
| Production local packaging | VERIFIED | Both multi-stage source builds succeeded. Docker brought up PostgreSQL, Redis, RabbitMQ, MinIO, Spring Boot and the static frontend in the isolated release project. HTTP and local HTTPS smoke and Chrome portfolio tests passed. A PostgreSQL restore recovered all 12 migration records. |
| Release security gate | BLOCKED | npm audit and Gitleaks passed. Trivy findings were reduced through compatible package updates. Spring WebMVC, the existing MinIO image, and critical infrastructure advisories remain open. See [security findings](SECURITY.md#release-scan-findings). |
| GitHub workflows and public deployment | BLOCKED | CI and protected delivery definitions passed local actionlint validation. A reviewed commit and push, actual GitHub run, and public release each require the approval checkpoint in the [deployment guide](DEPLOYMENT.md). |
| Stage 8 performance evidence | VERIFIED | Captured warm and cold discovery timings, booking contention, and small eligibility, dataset submission and notification samples. The warm hit ratio was 99.4%. The warm samples improved and the cold doctor sample slowed against the previous local run. [Benchmark details](PERFORMANCE_BENCHMARKS.md) |

See [testing](TESTING.md), [security](SECURITY.md), [operations](OPERATIONS_RUNBOOK.md), [interview preparation](INTERVIEW_GUIDE.md), [resume project](RESUME_PROJECT.md) and [demonstration guide](DEMO_GUIDE.md).

## Final verification checkpoint — 18 December 2026

Project status: **DEVELOPMENT_INCOMPLETE** while final verification and release security remediation remain open. The configured [GitHub repository](https://github.com/dharineesh-812/healthbridge) is public, with default branch `main`. Local HEAD is `9f8f5bd7b0a5d02f59282a246466468416da2ab2`; the Stage 4–8 candidate remains uncommitted. GitHub reported no push workflow run for that SHA. No new commit, push, paid resource or public application deployment has been approved.

Fresh frontend lint, TypeScript, Vite production build, 29 Vitest tests and npm vulnerability audit passed. Docker Desktop recovered from its initial stopped state, and the development launcher packaged the backend and started its supporting services. Both local development endpoints returned HTTP 200. The isolated backend suite passed all 55 tests with zero failures, errors or skips. The 100-patient HTTP booking race produced one confirmation, 99 slot conflicts, one active appointment, and zero unexpected errors (mean 404.64 ms, p95 689.60 ms on this local run). Fresh source-based Compose builds of the backend, frontend and storage images succeeded using the build cache, and all release containers became healthy. The hosting comparison was refreshed in INR with a conditional free Arm option and current paid VPS and managed estimates.

Fresh Chrome runs passed identity, discovery, simulated insurance, and consent-governed research, including withdrawal and denial of an old ticket. The isolated release passed direct HTTP at `127.0.0.1:18080`, locally trusted HTTPS at `localhost:18443`, and authenticated Chrome checks for secure cookies, refresh, mobile search, administration, read-only registration, and logout. Gitleaks scanned three Git history commits and approximately 1.32 MB of Git-eligible candidate text with zero leaks. Actionlint found an unused shell retry variable, which was corrected. The desktop transport interrupted the remaining browser and scanner runs; those checks were restarted. New compatible PostgreSQL, Redis and RabbitMQ image digests were downloaded for comparison without replacing existing data or containers.

Remaining final release work: rerun corrected workflow lint, repair the unavailable Nginx package revision, verify the updated Redis pin and broker health checks in the isolated release stack, rebuild the final source candidate and repeat all seven image scans with the current database. Remediate critical and fixable-high findings without weakening the CI gate, including the Spring WebMVC and storage blockers. Request explicit commit/push approval after candidate review, verify CI on the resulting SHA, and only after the gate passes obtain separate hosting/budget, credential, hostname and public exposure approval, deploy and execute the authenticated post-deployment checklist.

Verification resumed after the user's clarification to continue toward deployment. The fresh visual sweep passed 198 route-width checks and six accessibility scans before the subsequent global layout changes. Fresh Chrome appointment testing confirmed a booking during a RabbitMQ outage and recovered both queued events, plus booking, rescheduling, cancellation, FIFO offers and notifications. A fresh medical-record browser run passed after restoring the synthetic-only development scanner setting, including the MinIO outage, recovery with identical bytes, and five deliberate HTTP 404 authorization denials. Fresh Trivy database scans confirmed remaining release findings. The compatible Redis 7.4.12 candidate had no critical findings and was selected in the release Compose configuration; its updated stack verification is pending. RabbitMQ restart testing revealed that an existing container can retain a stopped broker application despite a live TCP port. Both Compose health checks now require the broker application to be running, and the restart harness explicitly stops the test broker before restarting. A no-cache security rebuild exposed an unavailable Nginx package revision and needs a supported package pin and successful release rebuild. Public deployment remains subject to approval and the release security gate.

The corrected operations regression passed, including the same outbox event publishing after a full application restart, Redis fallback and recovery, administrator role protection and six viewport widths.

The subsequently requested full-width frontend refinement uses the live development app and targeted frontend verification only. Further Docker rebuilds and backend suite reruns for these CSS changes are deferred. After the layout is verified, the release candidate must be rebuilt and checked as part of the separately pending deployment preparation.

## Global full-width frontend refinement

The shared public and authenticated containers now fill the available width, with 16/20/24/32px gutters, aligned navigation and page content, and a collapsible 248px workspace rail. Provider results have a 272px filter rail and responsive card columns. Focused forms keep their reading widths. Research, appointment and medical tables contain their horizontal scrolling. The targeted frontend checks passed lint, TypeScript, the Vite production build and all 29 Vitest tests. The final expanded Chrome sweep passed 376 checks (47 routes across eight viewport widths) and six accessibility scans, including four role workspaces, keyboard and touch navigation and filter drawers, and sidebar collapse. No unexpected API or browser errors were reported. A separate Chrome discovery regression passed hospital and affiliation review, visibility, scheduling, leave, doctor and hospital details, filters and explained ranking against the refined layout.

Actual captures: [previous discovery](screenshots/frontend/after-discovery-1440.jpg), [new discovery at 1440px](screenshots/full-width/after-discovery-1440.jpg), [new discovery at 2560px](screenshots/full-width/after-discovery-2560.jpg), [patient at 1440px](screenshots/full-width/after-patient-1440.jpg), [patient at 2560px](screenshots/full-width/after-patient-2560.jpg), [patient mobile](screenshots/full-width/after-patient-390.jpg), [doctor](screenshots/full-width/after-doctor-1440.jpg), [researcher](screenshots/full-width/after-researcher-1440.jpg), [administrator](screenshots/full-width/after-admin-1440.jpg). The updated [design system](FRONTEND_DESIGN_SYSTEM.md) records the shared width, color and responsive conventions.

## Stage 8 security remediation and release candidate

| Area | Status | Evidence |
| --- | --- | --- |
| Spring security baseline | VERIFIED | Spring Boot 4.0.11, Spring Framework 7.0.12, Jackson 2 compatibility, Spring AMQP queue count update and updated Testcontainers artifacts. All 55 backend tests passed, including the 100-patient race with one successful booking and 99 slot conflicts. |
| Storage replacement | VERIFIED | Silo 20261216 retains the S3 SDK and API contract. The medical and research integration tests used the new image and passed. The isolated release's 22 original storage files were cloned and compared byte-for-byte before startup. The old volume remains intact. A direct synthetic S3 check verified write and read permissions in both authorized prefixes, HTTP 403 for anonymous access, and denial of a write outside the permitted prefixes. |
| PostgreSQL migration | VERIFIED | Patched PostgreSQL 17 Alpine with Go 1.27.5-rebuilt gosu. A logical backup was restored into a new named volume and all five recorded counts matched, including 12 successful Flyway migrations and one account. Old database volume retained. |
| Docker packaging | VERIFIED | Backend, frontend, storage, PostgreSQL, Redis, RabbitMQ and TLS images built successfully. The frontend package floor is Nginx 1.30.9-r0. |
| Image security gate | VERIFIED | All seven final candidate scans had zero critical and zero fixable-high findings. Six also had zero high findings. Silo reported one upstream high without a Trivy-listed fix; its vendor documents the patch. The scanner gate and original severity criteria remain in effect. |
| Release smoke | VERIFIED | All services became healthy. Direct HTTP and locally trusted HTTPS passed again after the final TLS rebuild. Chrome verified secure cookies, refresh, role protection and logout. The running image IDs for all seven services matched the scanned candidate images. |
| Frontend and CI | VERIFIED | Fresh frontend lint, TypeScript, Vite and 29 Vitest tests passed. npm audit had zero vulnerabilities. Updated workflow syntax and delivery scripts passed actionlint and ShellCheck. The publishing workflow scans the exact images before pushing. Gitleaks reported zero findings in three committed revisions and 1.34 MB of Git-eligible candidate text. The upgraded development OpenAPI catalogue returned 160 paths and Swagger HTTP 200. |
| Final local browser regression | VERIFIED | Development application was restarted on Spring Boot 4 with the existing local data preserved. All seven Chrome workflows passed: identity, discovery, appointments, simulated insurance, medical records, consent-governed research, and administrator operations. The final responsive sweep passed 376 route-width checks across 47 routes and eight widths, six targeted accessibility scans, and mobile keyboard/touch checks without unexpected API or page errors. |

The [security report](SECURITY.md#stage-8-remediation-candidate) documents the scan results, and the [operations runbook](OPERATIONS_RUNBOOK.md#stage-8-data-migration-for-an-existing-release) explains the guarded migration for any existing release. The verified local preview is `http://127.0.0.1:18080` or `https://localhost:18443` with its local certificate authority. The original release database and storage volumes, logical backup and cloned volumes are retained.

All eight stages are locally verified. The candidate is **DEPLOYMENT_READY**. Approval is required before creating the proposed `feat: finalize HealthBridge for production deployment` commit and pushing to the existing [GitHub repository](https://github.com/dharineesh-812/healthbridge). Local and remote `main` both still point to `9f8f5bd7b0a5d02f59282a246466468416da2ab2`. The next external action is the approved commit and push, followed by verification of CI on its exact SHA. External provisioning and public rollout require the separate hosting and budget approval in the [deployment guide](DEPLOYMENT.md). No cloud resources have been provisioned and no public application deployment has occurred.
