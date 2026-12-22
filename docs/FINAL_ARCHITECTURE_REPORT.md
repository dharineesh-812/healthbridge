# Final architecture and release review

## Repository and implementation audit

The review started from clean `main` at `2a7cae7bae5c9253996b935efd1fe5bb1cf1be8c`. Fetching GitHub confirmed zero commits ahead or behind `origin/main`. The previous repository restructuring was already published and its five independent CI jobs passed. The preferred development stack consists of two Spring Boot executables, a React application and shared supporting infrastructure within one repository.

The audit examined the tracked file tree, project instructions, Maven modules, service configuration, migrations, security filters, identity event producer and consumer, API routing, Docker overlays, scripts, feature tests, CI workflow and recorded browser evidence. The Git tree contains 372 tracked files at the starting commit, with no tracked `node_modules`, Maven `target`, private signing keys, database dumps or root `.env`. No additional AI service appears in the tracked application tree. The ignored local `infra` directory is outside the published layout.

| Module or stage | Classification | Evidence and remaining work |
| --- | --- | --- |
| Architecture and repository | VERIFIED_COMPLETE | Two independent modules and images, separate database credentials and private production networks, verified remote restructuring. |
| Stage 1 account lifecycle and browser authentication | VERIFIED_COMPLETE | Standards-based OAuth/OIDC, registration, approval, suspension, password change, token renewal and revocation. Fresh local HTTPS browser check passed. |
| Account role policy | VERIFIED_COMPLETE | Public role selection and administrator provisioning are supported. The approved production policy keeps assigned roles fixed and requires a separate account for a different role. Existing healthcare ownership and consent relationships remain attached to the original account. |
| Stage 2 discovery | VERIFIED_COMPLETE | Verified doctor and hospital directory, affiliation, schedules, exceptions and explained preference matching were covered by prior isolated integration and browser runs on unchanged application source. |
| Stage 3 appointments | VERIFIED_COMPLETE | Locking, request idempotency, cancellation, rescheduling, waitlists and ownership verified. The previous 100-request race produced one successful booking and 99 conflicts. |
| Stage 4 insurance | VERIFIED_COMPLETE | Multiple fictional providers, expiry, timeout handling, preauthorization, and self-pay covered. Estimates are simulated. |
| Stage 5 records | VERIFIED_COMPLETE | Private access, grant revocation, notes, prescriptions, upload controls and audit verified with synthetic fixtures. |
| Stage 6 research | VERIFIED_COMPLETE | Approval, consent, bounded aggregate releases, export and withdrawal invalidation verified. |
| Stage 7 infrastructure | VERIFIED_COMPLETE | Reference caching, rate controls, outbox delivery, duplicate suppression, retries, dead letters and recovery covered. The final review added direct Core, database and storage outage observations. |
| Comparative performance verification | PARTIALLY_IMPLEMENTED | Historical local catalog benchmarks and booking race timings exist. Comparable baseline samples for every workload and production capacity measurements are unavailable. |
| Stage 8 local release | VERIFIED_COMPLETE | Existing TLS release, independent containers, five successful remote CI jobs, image gate, current lint/build/tests and fresh HTTPS browser workflow. |
| Production scanner and public deployment | BLOCKED | Configure and verify a production scanner for writable medical uploads, approve the public synthetic-demo policy, prepare host-specific backups and credentials, publish exact reviewed images and obtain deployment approval. |

## Architecture, data ownership and security

The services use Java 21, Spring Boot 4.0.11, Spring Security, Spring Authorization Server, Flyway, JPA/JDBC, MySQL 8.4 and PostgreSQL 17. React, TypeScript, Vite, Tailwind CSS, Axios and TanStack Query implement the browser application. Redis, RabbitMQ, MinIO-compatible Silo storage, Nginx and Caddy provide infrastructure. Both backends are independently packaged in the Maven reactor. See [architecture](MICROSERVICES_ARCHITECTURE.md), [database ownership](DATABASE.md), [API](API.md) and [security](SECURITY.md).

The verified migration rehearsal restored 376 original synthetic accounts and copied them with stable UUIDs and compatible hashes to MySQL. An idempotent second run inserted zero new accounts. RabbitMQ synchronized all 376 identities to Core. The storage clone compared 57 objects against the original. The source records, hash rollback data and named volumes were retained. OAuth's MySQL grant and audit records have their own Flyway history. Core's PostgreSQL schema retains healthcare ownership, event processing and the minimal versioned identity projection.

OAuth implements authorization code with S256 PKCE, RS256 persistent keys, JWKS, token rotation and revocation. Core validates access tokens locally and checks current OAuth token activity for sensitive operations. This supports fault isolation while limiting stale access. The verified release image scan found zero critical and zero fixable-high vulnerabilities on nine matching images. A storage component had one upstream unfixed high finding. The prior Gitleaks candidate scan was clean. The medical scanner requirement and upstream finding remain release considerations.

## Verification and local operation

| Check | Evidence |
| --- | --- |
| Full backend regression baseline | 58 passing tests (3 OAuth and 55 Core) on the same application source. Core business tests use the compatibility authentication profile and are complemented by live split browser runs. |
| Current targeted backend rerun | 3 OAuth MySQL and 8 Core PostgreSQL appointment integration tests passed, zero failures/errors/skips. Offline Maven build succeeded with cached dependencies on the installed Java 25 JDK targeting Java 21. |
| Frontend regression | The original review passed 8 files and 29 tests. After removing the public health panel and its obsolete tests, the revised suite passed 7 files and 19 tests, ESLint and the production build. The landing page made zero health-check requests across the former 30-second polling interval. Chromium verified zero horizontal overflow at 280, 320, 360, 390, 768, 1024, 1440 and 1920 pixels, with a single-row header and working drawer at 320 pixels. |
| Previous split browser workflows | Identity, provider discovery, appointments, insurance, medical records, research and administrator operations passed against the migrated synthetic rehearsal. |
| Fresh split browser workflow | HTTPS registration, PKCE, onboarding, session restoration, JWT rejection, role and clinical authorization, logout, password change, administrator operations and metrics passed. |
| Appointment concurrency rerun | 100 distinct requests, 1 success, 99 expected conflicts, 1 active appointment and final slot `BOOKED`. Mean 1586.48 ms, P95 2366.71 ms, 39.84 requests/s and zero unexpected errors in the current local test. A 12-request identical idempotency-key race also returned 12 original successful responses and persisted one appointment. |
| Failure recovery | Previous broker, OAuth and MySQL outages and event duplicate/DLQ checks passed. Fresh Core, PostgreSQL and storage interruption results are in [failure recovery](FAILURE_RECOVERY.md). |
| Startup/shutdown | Default development launcher now uses the split project. Infrastructure readiness precedes OAuth, then Core and the frontend. The existing HTTP preview came up healthy, reported its actual ports, then stopped gracefully while the entire named-volume inventory remained unchanged. |
| GitHub CI | [Run 50842294185](https://github.com/dharineesh-812/healthbridge/actions/runs/50842294185) passed `backend (oauth-service)`, `backend (core-service)`, `frontend`, `two-service-images` and `release`. The new launcher/documentation changes await commit and fresh CI. |

The isolated HTTP verification used frontend `http://127.0.0.1:5174`, OAuth `http://127.0.0.1:8084` and Core `http://127.0.0.1:8083`. The HTTPS preview uses `https://localhost:18444` and exposes only its TLS gateway. All nine HTTPS containers reported healthy at the final check. The temporary integration containers and HTTP preview were stopped. The HTTPS preview retains independent MySQL, PostgreSQL, RabbitMQ, Redis and private storage networks. The standard development ports are 5173, 8081 and 8082. See [manual and scripted startup](LOCAL_DEVELOPMENT.md) and [release report](TWO_SERVICE_RELEASE_VERIFICATION.md).

```powershell
.\scripts\start-dev.ps1 -EnvironmentFile .dev-runtime\split-preview.env -NoBuild
.\scripts\stop-dev.ps1 -EnvironmentFile .dev-runtime\split-preview.env
```

Use the same environment file and optional project name for both commands. The original compatibility launcher requires `-Legacy`. The release preview uses the existing local HTTPS overlay. Before the review C: had about 31.8 GiB free and D: about 180 GiB. At the final check C: had 25.5 GiB and D: 180 GiB free. The review reused installed browser binaries, cached dependencies and existing images. No data cleanup, cloud provisioning or public publishing was performed.

## Implementation checklist and release gates

- [x] Audit repository, remote, development stages and existing architecture.
- [x] Retain verified two-service ownership, migration and rollback paths.
- [x] Confirm monorepo and prior GitHub CI evidence.
- [x] Correct the generic default startup and shutdown routing, dependency checks, disk check, startup sequencing and URL display.
- [x] Refresh frontend and HTTPS browser verification and check local fault isolation.
- [x] Reconcile architecture, security, API, testing and interview documentation with the split deployment.
- [ ] Approve commit/push and verify the updated SHA and CI workflow.
- [ ] Resolve explicit production scanner configuration for a writable medical demo and approve the production presentation/data policy.
- [ ] Approve deployment target, budget, DNS, backup/cutover and any public publication. Validate the exact deployed image tags and hosted application.

The revision changes `scripts/start-dev.ps1`, `scripts/start-two-service.ps1`, and `scripts/stop-dev.ps1`, plus `README.md` and the affected guides. It also removes the public system health panel, its API and polling code, adds a landing page regression test and corrects the narrow landing header. The split browser harness now checks 320-pixel overflow. There are no Java, schema, Dockerfile or GitHub workflow changes in this revision. Verification used `git fetch --all --prune`, `git rev-list --left-right --count main...origin/main`, `npm run lint`, `npm test`, `npm run build`, the local HTTPS `frontend/e2e/two-service.mjs` harness, and the project-scoped PowerShell launcher with `-NoBuild -NoBrowser`. A targeted offline Maven `test` run selected `OAuthIntegrationTest` and `AppointmentIntegrationTest`. PowerShell parsing and `git diff --check` were also checked. Gitleaks scanned the initial candidate diff and report text with zero findings. The GitHub workflow jobs were fetched directly to reconfirm their conclusions. Branch protection settings were unavailable through the connected GitHub operations.

For affordable portfolio hosting, the earlier [deployment cost comparison](DEPLOYMENT.md#cost-comparison) evaluated local hosting, an 8 GB VPS and conditional free Arm hosting. Its dated prices need confirmation before ordering. A single host has shared failure exposure. This review did not create cloud resources or request production data changes.

## Acceptance classification

**DEVELOPMENT_INCOMPLETE** under the full final brief because longitudinal comparative performance evidence and production-specific upload scanning remain open. The fixed-role policy has been approved. The existing release baseline remains verified for local synthetic demonstration. Deployment and public verification remain pending.
