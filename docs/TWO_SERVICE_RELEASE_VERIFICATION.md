# HealthBridge two-service release verification

Local release verification completed on 20 December 2026. The approved release was subsequently committed and pushed, and all five GitHub Actions jobs passed on `3b7d9b8`. The repository paths in this report reflect the later monorepo restructuring. The original monolith and persistent data remain available for rollback. Production cutover requires approval.

## Architecture and ownership

```mermaid
flowchart LR
  U[React browser] --> E[Caddy / Nginx edge]
  E --> O[OAuth Service]
  E --> C[Core Service]
  O --> M[(MySQL 8.4)]
  O --> R[RabbitMQ identity outbox]
  R --> C
  C --> P[(PostgreSQL 17)]
  C --> X[Redis reference cache]
  C --> S[Private object storage]
  C -. JWKS and sensitive introspection .-> O
```

The previous backend was one modular Spring Boot application. The new Maven reactor has `backend/oauth-service/` and `backend/core-service/`, with independent executable jars and image builds. The existing `frontend/` remains a React and TypeScript application. OAuth owns authentication, identity and OAuth authorization records in MySQL. Core owns profiles, discovery, appointments, simulated insurance, clinical data, consent, research and healthcare event processing in PostgreSQL. The separate data networks restrict each service to its own database.

## Local service addresses

| Component | Migrated rehearsal | HTTPS release preview |
| --- | --- | --- |
| Browser | `http://127.0.0.1:5173` | `https://localhost:18444` |
| OAuth Service | `127.0.0.1:8081` | Private port 8081 |
| Core Service | `127.0.0.1:8082` | Private port 8082 |
| MySQL | 3307 | Private port 3306 |
| PostgreSQL | 15432 | Private port 5432 |
| RabbitMQ | 5673 | Private port 5672 |
| Redis | 6380 | Private port 6379 |
| Object storage | 19000 | Private port 9000 |

The HTTPS browser checks use a validated local Caddy certificate and its public-key pin. The HTTPS deployment overlay exposes only the edge and binds it to loopback by default.

## Migration and verification results

| Check | Measured result |
| --- | --- |
| Original database restore | 376 active accounts and 12 previously applied migrations recovered |
| Migrated identity counts | 1 administrator, 89 doctors, 249 patients and 37 researchers |
| MySQL migration | First run inserted 376, repeat inserted zero and matched all 376 |
| Identity projection | 376 published migration events and 376 original accounts projected at version 1 |
| Object storage restore | 57 files cloned and compared against the original |
| OAuth integration | 3 MySQL Testcontainers tests passed, including PKCE, token rotation, suspension, rate limiting, password change and correlation |
| Healthcare regression | 55 Core tests passed using the legacy compatibility authentication profile |
| Appointment race | 100 concurrent requests, 1 successful booking, 99 slot conflicts, 1 active appointment |
| Frontend | 29 tests passed, lint and production build passed, npm audit reported zero vulnerabilities |
| Split browser flows | Migrated administrator, provider discovery, appointments, waitlists, insurance, clinical records, research consent and exports, system operations |
| HTTPS and account security | PKCE, password change, session restoration and logout, Secure and HttpOnly cookie, tampered JWT rejection and role protection |
| Broker recovery | Registration committed during outage and exactly one projection appeared after recovery |
| OAuth recovery | Cached-key Core account access remained available, sensitive clinical access returned 503 until OAuth recovered |
| MySQL recovery | OAuth readiness returned 503 while Core readiness returned 200, then both returned 200 |
| Duplicate and stale events | One projected identity retained its latest version |
| Poison message | Deliberately invalid synthetic payload reached the identity DLQ |
| Correlation | HTTPS request ID persisted to its outbox row and synchronized to Core |
| Security image gate | Nine matching running image IDs, zero critical and zero fixable-high findings. One upstream storage high finding had no listed fix |
| Credentials | Gitleaks reported zero findings on approximately 1.70 MB of Git-eligible candidate text |
| CI configuration | Actionlint and diff whitespace checks passed locally |

OAuth uses Spring Authorization Server with an authorization code grant and S256 PKCE, externally stored RSA key material and public JWKS. Core checks RS256 signature, issuer, audience, expiration, scope, stable UUID, identity version and role. Sensitive operations also check OAuth token activity. The browser keeps the access token in memory and uses server-held rotating refresh tokens. Password changes invalidate persisted grants, increment identity version and write an audit event. Identity transactions enqueue outbox events before the publisher sends them to RabbitMQ with confirmation. Core projections use event receipts and version checks for repeat delivery.

## Release setup

For a fresh isolated development preview, generate a private environment and use the supplied PowerShell scripts.

```powershell
node scripts/make-two-service-env.mjs .dev-runtime/split-preview.env
.\scripts\start-two-service.ps1 -EnvironmentFile .dev-runtime\split-preview.env
.\scripts\stop-two-service.ps1 -EnvironmentFile .dev-runtime\split-preview.env
```

For the HTTPS release use the manifests `docker-compose.yml`, `compose.two-service.yaml` and `compose.two-service.release.yaml` with the reviewed commit-tagged images. The detailed deployment and recovery instructions are in [DEPLOYMENT.md](DEPLOYMENT.md) and [DATABASE_MIGRATION.md](DATABASE_MIGRATION.md).

## Remaining production gates and limitations

- The preceding release passed GitHub CI on `3b7d9b8`. The approved monorepo restructuring passed all five jobs on `2a7cae7` ([run 50842294185](https://github.com/dharineesh-812/healthbridge/actions/runs/50842294185)). The publishing workflow scans the exact tagged images before publishing them.
- Production cutover requires a current backup, credential and identity migration reconciliation, protected signing-key and environment configuration, and approval for hosting and any persistent data cleanup.
- Legacy password hashes and refresh grants are retained in the original PostgreSQL schema during the rollback window. Removal requires an approved cutover and cleanup procedure. Rolling back after new split writes requires separate reconciliation.
- Browser HTTP sessions are held in process memory and require reauthentication following an OAuth restart. OAuth authorization records persist in MySQL.
- Account roles are assigned at registration or administrator provisioning and remain fixed under the approved production policy. A different role requires a separate account, preserving the original healthcare ownership and consent relationships. Password reset was outside the existing feature set.
- The 100-request race proves the preserved transactional Core implementation with the compatibility authentication profile. The split browser test independently exercises live appointment booking and waitlist flows.
- Production medical upload scanning requires the configured scanner. The migrated local rehearsal uses the existing synthetic-data development scanner policy.
- Split publication is configured in CI/CD. Production host rollout and provisioning require authorization and the migration procedure. The local HTTPS preview is a development verification environment.

At the final disk check, C: had approximately 21.3 GiB free and D: had approximately 180 GiB free. The preceding Docker check reported 6.9 GB of images, 5.1 GB of local volumes and 7.5 GB of build cache across the whole engine. This includes unrelated Docker projects and retained rollback volumes. No blanket cleanup was run.
