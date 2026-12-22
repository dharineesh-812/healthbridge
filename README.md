# HealthBridge

HealthBridge is a healthcare coordination platform for patients, healthcare professionals, researchers and administrators. It brings provider discovery, appointment scheduling, simulated insurance eligibility, private medical records and consent-governed research into one application.

## Why HealthBridge?

Patients frequently use separate systems to find care, book consultations, check insurance and share records. HealthBridge connects these workflows while enforcing appointments, record grants, research consent and role-based authorization on the server.

## Features

- Provider discovery by specialization, location and preferences.
- Transactional booking, cancellation, rescheduling and waiting lists.
- Simulated multi-provider insurance eligibility and preauthorization.
- Private records, consultation notes, prescriptions and revocable patient access grants.
- Consent-based synthetic research cohorts, aggregate analytics and controlled exports.
- Administrator verification, operations monitoring, durable event delivery and recovery.

## Architecture

```mermaid
flowchart LR
  UI[React / TypeScript] --> Edge[Nginx / Caddy]
  Edge --> OAuth[OAuth Service]
  Edge --> Core[Core Service]
  OAuth --> MySQL[(MySQL)]
  OAuth --> Broker[RabbitMQ]
  Broker --> Core
  Core --> PostgreSQL[(PostgreSQL)]
  Core --> Redis[(Redis)]
  Core --> Storage[Private S3-compatible storage]
  Core -. Public JWKS and sensitive introspection .-> OAuth
```

| Component | Stack and responsibility |
| --- | --- |
| Frontend | React, TypeScript, Vite, Tailwind CSS, Axios and TanStack Query |
| OAuth Service | Java 21, Spring Boot, Spring Security, OAuth 2.0/OpenID Connect, MySQL and Flyway. Owns identities, authorization grants and signing keys. |
| Core Service | Java 21, Spring Boot, PostgreSQL and Flyway. Owns healthcare profiles, appointments, insurance, records, consent and research. |
| Infrastructure | Docker Compose, RabbitMQ, Redis, private S3-compatible storage, Nginx and Caddy |
| Verification | JUnit, PostgreSQL/MySQL Testcontainers, Vitest, Playwright and GitHub Actions |

Authentication uses authorization code with S256 PKCE, RS256-signed access tokens, public JWKS, rotating server-held refresh tokens and a versioned identity projection. Sensitive Core routes recheck token activity with OAuth. See [OAuth security](docs/OAUTH2_SECURITY.md) and [architecture](docs/MICROSERVICES_ARCHITECTURE.md).

## Repository structure

```text
HealthBridge/
├── backend/
│   ├── core-service/
│   ├── oauth-service/
│   ├── .mvn/
│   ├── mvnw
│   ├── mvnw.cmd
│   └── pom.xml
├── frontend/
├── infrastructure/
│   ├── docker/
│   ├── migration/
│   └── nginx/
├── scripts/
│   └── verification/
├── docs/
├── .github/workflows/
├── docker-compose.yml
├── compose.two-service.yaml
├── compose.two-service.release.yaml
└── compose.release.yaml
```

Each backend module has its own Spring Boot executable, configuration, tests and Dockerfile. The frontend retains its feature-based directory organization.

## Local setup

Prerequisites are Java 21, Node.js 22.18+ (or 24+), Docker Desktop with Linux containers, Git and PowerShell on Windows.

Clone the repository, then run from the repository root. For an **isolated two-service development preview**, generate private credentials only for a new project.

```powershell
git clone https://github.com/dharineesh-812/healthbridge.git
cd healthbridge
New-Item -ItemType Directory -Force .dev-runtime | Out-Null
node scripts/make-two-service-env.mjs .dev-runtime/split-preview.env
.\scripts\start-dev.ps1 -EnvironmentFile .dev-runtime\split-preview.env
```

On Linux, make the generated signing key readable by container group 10001 with mode 0640 before Compose startup. Keep the environment file and matching signing key private. For an existing installation, reuse its configured project, credentials and volumes. Follow the [database migration procedure](docs/DATABASE_MIGRATION.md) before switching identity ownership.

Open [http://127.0.0.1:5173](http://127.0.0.1:5173). Default development backend health endpoints are [OAuth on 8081](http://127.0.0.1:8081/actuator/health/readiness) and [Core on 8082](http://127.0.0.1:8082/api/v1/health/readiness).

Stop the same project while keeping its persistent data.

```powershell
.\scripts\stop-dev.ps1 -EnvironmentFile .dev-runtime\split-preview.env
```

Use `-NoBuild` to reuse existing images and `-NoBrowser` to suppress opening the frontend. Supply the same `-ProjectName` at startup and shutdown when using a nondefault Compose project. The compatibility development launcher is available with `-Legacy` and uses the root `.env` settings for the original PostgreSQL-backed identity flow. See the [local development and fixture guide](docs/LOCAL_DEVELOPMENT.md), [environment template](.env.example) and [deployment guide](docs/DEPLOYMENT.md).

## Verification

From the repository root:

```powershell
docker compose --profile medical build minio
.\backend\mvnw.cmd -f backend/pom.xml verify
.\backend\mvnw.cmd -f backend/pom.xml -pl oauth-service verify
.\backend\mvnw.cmd -f backend/pom.xml -pl core-service verify
cd frontend
npm ci
npm run lint
npm test
npm run build
```

See [testing](docs/TESTING.md), [API documentation](docs/API.md), [database ownership](docs/DATABASE.md), [security](docs/SECURITY.md), [project status](docs/PROJECT_STATUS.md), and the [final architecture review](docs/FINAL_ARCHITECTURE_REPORT.md).

## Screenshots

![HealthBridge landing page](docs/screenshots/frontend/after-landing-1440.jpg)

| Provider discovery | Patient workspace |
| --- | --- |
| ![Provider discovery](docs/screenshots/frontend/after-discovery-1440.jpg) | ![Patient workspace](docs/screenshots/frontend/after-patient-1440.jpg) |

Additional synthetic demonstration screens are in [the UI audit](docs/UI_UX_AUDIT.md).

## Deployment and limitations

The production Compose overlay uses private service networks, secure cookies and a single HTTPS edge. GitHub Actions builds and verifies both backends and the frontend, scans release images and supports approved publishing. Follow the [deployment guide](docs/DEPLOYMENT.md) and [operations runbook](docs/OPERATIONS_RUNBOOK.md) for deployment and recovery.

The application is a synthetic healthcare demonstration. Insurance estimates are simulated. Production document scanning requires a configured scanner, research output remains consent-scoped and aggregate-only, and an OAuth process restart requires browser reauthentication. Production cutover requires verified backups and explicit approval. See the [release verification report](docs/TWO_SERVICE_RELEASE_VERIFICATION.md).
