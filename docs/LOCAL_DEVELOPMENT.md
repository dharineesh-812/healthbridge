# HealthBridge local development and compatibility workflows

HealthBridge brings provider discovery, appointment booking, simulated insurance, private medical records and consent-based research into one TypeScript and Spring Boot application. It demonstrates how a healthcare coordination system can keep booking and access decisions transactional while processing notifications and dataset jobs asynchronously. The portfolio uses synthetic information.

## Engineering highlights

The Maven reactor in `backend/` builds `oauth-service` (MySQL identity and OAuth2/OIDC) and `core-service` (PostgreSQL healthcare operations). See the [architecture](MICROSERVICES_ARCHITECTURE.md), [migration instructions](DATABASE_MIGRATION.md), and [verification evidence](PROJECT_STATUS.md#two-service-transformation-verification). The compatibility launcher and fixtures in this guide retain the earlier Stage 8 rollback configuration. Use the [two-service quickstart](../README.md) for a fresh split preview.

| Feature | Implementation |
| --- | --- |
| Appointment consistency | PostgreSQL row locking, a unique occupied-slot constraint, and request idempotency. [Booking engine](APPOINTMENT_ENGINE.md) |
| Insurance estimates | Provider adapters produce comparable simulated results. Booking persists a validated eligibility snapshot. [Insurance engine](INSURANCE_ENGINE.md) |
| Private records and research | Grant-scoped document access, aggregate research releases, and synchronous consent withdrawal and export invalidation. [Medical records](MEDICAL_RECORDS.md) · [Research engine](RESEARCH_ENGINE.md) |
| Reliability | Redis reference caching and RabbitMQ consumers driven by a PostgreSQL transactional outbox. [Architecture](ARCHITECTURE.md) · [Database](DATABASE.md) · [API](API.md) |

See [release setup and deployment options](DEPLOYMENT.md), [security review](SECURITY.md), [test evidence](PROJECT_STATUS.md), [performance measurements](PERFORMANCE_BENCHMARKS.md), [screenshots](UI_UX_AUDIT.md#stage-8-screenshots), and [the demo guide](DEMO_GUIDE.md).

![HealthBridge landing page and provider search at 1440 pixels](screenshots/full-width/after-landing-1440.jpg)

| Stage | Implemented features |
| --- | --- |
| 1. Identity | Patient, doctor, and researcher accounts, role-specific profiles, administrator verification, BCrypt passwords, JWT access tokens, and rotating refresh cookies. |
| 2. Discovery | Verified hospitals and doctors, specialty and affiliation management, recurring consultation schedules and leave, provider filters, and explained preference matching. |
| 3. Appointments | Rolling slot publication, transactional booking, cancellation and rescheduling, FIFO waiting lists, role-specific appointment views, and in-app notifications. |
| 4. Insurance | Fictional insurer adapters, masked policy management, automatic eligibility comparison, simulated preauthorization, booking estimates and administrator configuration. |
| 5. Medical records | Private document storage, a patient timeline, published consultation notes and prescriptions, time-limited record sharing and operational auditing. |
| 6. Research | Versioned research proposals, educational review, voluntary patient consent, aggregate analysis, and controlled CSV export. |
| 7. Reliability | Reference caching, rate limits, transactional outbox, asynchronous notifications and jobs, and administrator operations. |
| 8. Release | Refined UI, a synthetic portfolio profile, production-mode containers, delivery workflows, and operational guides. The public release is gated by security review and approval. |

The compatibility environment runs the original modular monolith targeting Java 21. The split environment instead runs OAuth on MySQL and Core on PostgreSQL. Both use Spring Boot 4.0, Spring Security, and Flyway. Redis and RabbitMQ support caching and background events. New local and release installations use the maintained MinIO-compatible Silo object store. React, TypeScript, Vite, Tailwind CSS, Axios, and TanStack Query power the frontend. PostgreSQL owns the booking constraints and transaction state. See the [architecture overview](MICROSERVICES_ARCHITECTURE.md).

## Manual split startup

Use the existing private environment file for the selected Compose project. For a fresh synthetic preview, generate it with the command in the README. Start Docker Desktop and run the following from the repository root. The named project is isolated from the legacy deployment.

```powershell
$options = @('-p', 'healthbridge-two-service', '--env-file', '.dev-runtime/split-preview.env', '-f', 'docker-compose.yml', '-f', 'compose.two-service.yaml', '--profile', 'identity', '--profile', 'reliability', '--profile', 'medical', '--profile', 'two-service')
docker compose @options config --quiet
docker compose @options build oauth-service core-service frontend minio mysql postgres redis rabbitmq
docker compose @options up -d --no-build --wait --wait-timeout 240 mysql postgres rabbitmq redis minio
docker compose @options up -d --no-build --wait --wait-timeout 240 oauth-service
docker compose @options up -d --no-build --wait --wait-timeout 240 core-service
docker compose @options up -d --no-build --wait --wait-timeout 240 frontend
docker compose @options ps
docker compose @options port frontend 8080
# When finished
docker compose @options stop
```

The build command may be skipped when the required images already exist. Check each command's exit status before proceeding. The launcher automatically checks disk space, Docker readiness and the actual published application ports.

## Run the legacy rollback environment on Windows

### Accounts

Use **Sign in to your workspace** on the landing page. Choose **Create an account** for patient, doctor or researcher registration in the writable local environment. Doctors and researchers can edit their profiles while awaiting review. Administrators review credentials under **Verification queue** and manage account access under **All accounts**.

For local administrator provisioning, set `HEALTHBRIDGE_ADMIN_EMAIL` and `HEALTHBRIDGE_ADMIN_PASSWORD` in the ignored root `.env` before startup. Use a unique password of at least 12 characters and at most 72 UTF-8 bytes. Startup creates the administrator once. An existing public account cannot be promoted by setting its email here. After provisioning, the two values can be removed if the password is stored separately.

The startup script generates a persistent local JWT signing key. Manual deployments must supply `HEALTHBRIDGE_JWT_SECRET` as base64-encoded random bytes (at least 32 bytes). Access tokens last ten minutes. Refresh JWTs use a rotating, server-tracked HttpOnly cookie scoped to the authentication API. Secure cookies default on. The loopback development script configures HTTP locally. For POST, PUT, PATCH and DELETE requests, obtain a token with `GET /api/v1/auth/csrf`, retain the cookie and send the returned token in the `X-XSRF-TOKEN` header. Swagger UI is available at `/swagger-ui/index.html` on the backend.

Install a Java 21 JDK, Docker Desktop with Linux containers enabled, and Node.js 22.18+ from the 22 LTS line or Node.js 24 or newer. If another Java version is on your `PATH`, set `JAVA_HOME` to your Java 21 JDK. Start Docker Desktop, then run these commands from PowerShell in the project folder.

```powershell
.\scripts\start-dev.ps1 -Legacy
# When finished
.\scripts\stop-dev.ps1 -Legacy
```

The startup script starts PostgreSQL with Compose when the configured local port is free. It creates an ignored `.env` with a generated development password on first startup if needed. It builds Spring Boot with Maven Wrapper, installs frontend dependencies from the npm lockfile if needed, and waits for the direct and proxied health checks to report `UP`. It opens `http://127.0.0.1:5173` in your default browser. Pass `-NoBrowser` to skip opening the browser.

Copy `.env.example` to `.env` and set `POSTGRES_PASSWORD` before starting if you want to supply your own local settings or connect to an existing PostgreSQL instance. Use plain `KEY=value` entries. Keep the password that matches your existing database. You can set `POSTGRES_PORT` or `SERVER_PORT` to use a different port. The script points Vite at the configured backend port. Spring Boot and Vite listen on loopback when launched by the script.

Run `scripts/start-dev.ps1 -Legacy` again to reuse healthy services it already started. To restart after a configuration change, run `scripts/stop-dev.ps1 -Legacy` followed by `scripts/start-dev.ps1 -Legacy`. Shutdown stops the recorded Java and Vite processes and any PostgreSQL container the script started. It leaves the PostgreSQL volume in place. Backend and frontend logs are in `.dev-runtime/`.

The Windows launcher enables local Stage 7 infrastructure by default and generates local Redis and RabbitMQ credentials in the ignored `.env` when missing. Redis and RabbitMQ bind to loopback at ports 6379 and 5672 by default. RabbitMQ management is local on port 15672 and uses the configured credentials. Set `HEALTHBRIDGE_STAGE7_ENABLED=false` before launching for a Stage 6-style local run. Shutdown preserves the PostgreSQL, MinIO and RabbitMQ volumes and stops only recorded instances.

Open **System operations** as the local administrator to inspect health, the outbox, replayable failures and background jobs. Run `node e2e/operations.mjs` in `frontend` for the browser smoke check. Use `HEALTHBRIDGE_SIMULATE_STAGE7_OUTAGES=1` only on the dedicated local Compose development stack. Consult [operational visibility](OBSERVABILITY.md) and [local benchmarks](PERFORMANCE_BENCHMARKS.md).

### Try appointment booking with synthetic data

1. Set `HEALTHBRIDGE_DEV_SEED=true` in the ignored root `.env` and start the app. The development profile adds **Dr. Mira Example** and **Example Community Hospital** with a Monday schedule. Use example names and `example.test` addresses for manually registered accounts.
2. Register a patient and sign in. Search for the synthetic doctor under **Find doctors**, open the doctor details, and select **Book Appointment** at the hospital. Choose a published date, time, and consultation mode, then review and confirm.
3. Use **My appointments** to reschedule or cancel. To try a waiting list offer, use a second patient to join an occupied slot, cancel from the original patient, then accept the offer from the second patient's **Waiting list**.
4. Sign in as the locally provisioned administrator using the credentials from your ignored `.env`. To try the doctor dashboard, register a synthetic doctor, approve the doctor, approve their hospital affiliation, and add a recurring schedule. For immediate slot generation call `POST /api/v1/admin/appointment-slots/generate` as administrator or wait for the scheduler.

Default browser URLs are `http://127.0.0.1:5173`, `http://127.0.0.1:8080/api/v1/health`, and `http://127.0.0.1:8080/swagger-ui/index.html`. Your `.env` controls the backend and PostgreSQL ports.

### Try simulated insurance

1. Set `HEALTHBRIDGE_DEV_SEED=true` in the ignored root `.env`. To add the second demo affiliation, also set `HEALTHBRIDGE_INSURANCE_SEED_OUTSIDE_HOSPITAL=true`. Start or restart the development stack.
2. Register a patient with an `example.test` address, sign in and open **My insurance**. Add CareShield **Essential** with `CS-OK-EXAMPLE01`, MediSecure **Standard** with `MS-OK-EXAMPLE01`, and HealthGuard **Preauthorization** with `HG-OK-EXAMPLE01`. Enter a synthetic member name and your preferred declared dates. To try an optional seeded account, set `HEALTHBRIDGE_INSURANCE_DEMO_PASSWORD` to a unique local password before the first startup that provisions `insurance-demo@example.test`.
3. Find **Dr. Mira Example**, choose **Example Community Hospital**, and compare the plans. Try selecting an estimate, requesting simulated preauthorization or continuing as self-pay. The confirmation and **My appointments** show the selected payment preference. **Insurance history** shows the recorded checks.
4. For a timeout, add `HG-TIMEOUT-EXAMPLE02` on a HealthGuard plan. Other synthetic scenario names are `INVALID`, `EXPIRED`, `UNAVAILABLE`, `MALFORMED`, and `RATE_LIMITED`. At **Example Riverside Hospital**, CareShield Essential is out of network and CareShield Plus has a plan-specific override.
5. Sign in with the configured local administrator credentials and open **Insurance administration** to manage providers, plans, network entries and rules. To repeat the Chrome scenario, run `node e2e/insurance.mjs` from `frontend` with both demo affiliations enabled.

Insurance results are simulated estimates for demonstration purposes and do not guarantee actual coverage or claim approval. See the [insurance engine](INSURANCE_ENGINE.md).

### Try secure medical records

1. Run `./scripts/start-dev.ps1 -Legacy -NoBrowser` from PowerShell. The script keeps the existing volumes and running containers, builds the pinned MinIO-compatible Silo image if needed, generates local storage credentials in the ignored `.env`, and provisions the private bucket. The S3 API defaults to [port 9000](http://127.0.0.1:9000) and its local console to [port 9001](http://127.0.0.1:9001).
2. Use synthetic data. To make files available without a scanner in development, set `HEALTHBRIDGE_DEV_SEED=true` and `HEALTHBRIDGE_MEDICAL_DEV_ALLOW_UNSCANNED=true` in the ignored `.env`, then restart. The UI marks these files as development validation only. Alternatively configure a controlled clamd with `HEALTHBRIDGE_CLAMD_HOST`. An unavailable scanner leaves files quarantined outside the explicit development bypass.
3. Register a patient with an `example.test` address, sign in and open **Medical records**. Create a new record, upload a synthetic PDF, JPEG or PNG, and use **Medical history timeline** or **Record access**. For the optional seeded records account, also set `HEALTHBRIDGE_MEDICAL_DEMO_SEED=true` and a unique `HEALTHBRIDGE_MEDICAL_DEMO_PASSWORD` before provisioning `medical-demo@example.test`.
4. Verified doctors open **Consultation records** from an assigned appointment and ask the patient for the reference on an individual record. Patients review the request in **Record access**. Check in before drafting a note or prescription, and complete the consultation before publishing. Administrators use their existing local credentials and open **Medical record operations**.
5. Run `node e2e/medical-records.mjs` from `frontend` with the stack running and either a scanner or the explicit development bypass enabled. The test provisions synthetic accounts and waits for its appointment to start before completing it.

The Maven verification suite launches a separate MinIO container and PostgreSQL database. On a clean checkout, run `docker compose --profile medical build minio` before `backend/mvnw.cmd -f backend/pom.xml verify`. See [medical records](MEDICAL_RECORDS.md), [object storage](OBJECT_STORAGE.md) and [record access control](RECORD_ACCESS_CONTROL.md).

## Run manually on Windows

Use these commands if you prefer to run the components in separate terminals.

```powershell
java -version
docker compose version
if (!(Test-Path .env)) { Copy-Item .env.example .env }
```

Set `POSTGRES_PASSWORD` in `.env`. Use plain `KEY=value` entries for the local file. Compose and the application both read it from the project folder. Operating-system environment variables can override the file. If port 5432 is already in use, change `POSTGRES_PORT` in the same file.

```powershell
docker compose config --quiet
docker compose up -d --wait
.\backend\mvnw.cmd -f backend/pom.xml clean verify
java '-Duser.timezone=UTC' -jar backend/core-service/target/healthbridge-core-0.1.0-SNAPSHOT.jar
```

Maven Wrapper downloads the pinned Maven distribution on its first run. Maven compiles the Java sources and packages a runnable JAR with its dependencies. Both startup methods use UTC for the local JVM so JDBC sends a time zone that PostgreSQL accepts even when Windows supplies a legacy alias. Flyway applies any pending migrations before the application is ready.

## Try consent-based research with synthetic data

Set `HEALTHBRIDGE_DEV_SEED=true`, `HEALTHBRIDGE_RESEARCH_DEV_SEED=true`, and a unique `HEALTHBRIDGE_RESEARCH_DEMO_PASSWORD` in the ignored root `.env`. Start or restart the development stack. The seed creates 120 fictional adult patient accounts and five fictional researcher accounts. It supplies demonstration proposals and, when an administrator is provisioned, example decisions, consents, and aggregate releases.

1. Sign in as `research-demo@example.test` with the configured research demo password. Create a proposal, request age groups, choose ages 18–29, and submit.
2. Sign in as the configured local administrator and approve the proposal and its categories. Enable aggregate CSV if requested and appropriate for the demo.
3. Sign in as the researcher, preview the cohort, and start recruitment. Sign in as synthetic patients `research-patient-001@example.test` through `research-patient-014@example.test` with the same configured demo password. Grant consent to enough participants to meet the ten-person threshold, and decline or leave a request unanswered to see how inclusion works.
4. Generate a dataset, open analytics, and export CSV if every contributing participant allowed it. Withdraw a consent on the patient page, verify the old version is no longer available, and request generation again. The new release depends on participation and privacy checks.
5. Run `node e2e/research.mjs` from `frontend` for the Chrome workflow with synthetic fixtures. See the [research engine](RESEARCH_ENGINE.md) and [data privacy controls](DATA_PRIVACY.md).

## Run the frontend

With the backend running, open another PowerShell window in the project folder. Use Node.js 22.18+ from the 22 LTS line or Node.js 24 or newer.

```powershell
cd frontend
npm.cmd ci
npm.cmd run dev
```

Open the local URL printed by Vite, usually `http://localhost:5173`. **System status** checks the API through the Vite proxy. **Care discovery** opens provider search and preference matching.

Vite sends same-origin `/api` calls to `http://127.0.0.1:8080`. If Spring Boot uses a different port, copy `frontend/.env.example` to `frontend/.env`, update `HEALTHBRIDGE_API_TARGET`, and restart Vite. For a deployment, serve `frontend/dist` and route `/api` to Spring Boot on the same origin.

```powershell
npm.cmd test
npm.cmd run lint
npm.cmd run build
npm.cmd run preview
```

The build type-checks TypeScript and writes the optimized site to `frontend/dist`. Serve `index.html` for direct frontend routes while keeping the `/api` proxy intact. For live browser regression tests, start the stack with local administrator credentials and the relevant demo configuration. From `frontend` with Chrome installed, run `node e2e/identity.mjs`, `node e2e/discovery.mjs`, `node e2e/appointments.mjs`, `node e2e/insurance.mjs`, `node e2e/medical-records.mjs`, and `node e2e/visual.mjs after`. The browser tests create uniquely named synthetic records in the development database. `backend/mvnw.cmd -f backend/pom.xml verify` uses separate PostgreSQL Testcontainers databases for backend tests.

On Windows, use `backend/mvnw.cmd -f backend/pom.xml test` for backend tests while Spring Boot is running. Stop the development app before `backend/mvnw.cmd -f backend/pom.xml verify` so Maven can replace the packaged JAR.

See the [frontend design system](FRONTEND_DESIGN_SYSTEM.md) and [UI audit](UI_UX_AUDIT.md) for the role workspaces, responsive layout, and screenshots.

## Booking verification and limits

The PostgreSQL concurrency suite ran 100 simultaneous booking requests from distinct patients. One request returned HTTP 201, 99 returned HTTP 409, PostgreSQL recorded one active appointment, and the slot ended `BOOKED`. Twelve concurrent requests with the same patient, payload, and idempotency key all returned the original successful response and produced one appointment.

Rescheduling keeps the same doctor and hospital affiliation. The local fee currency is INR, and video consultations require a separate conferencing service. The waiting list displays status and offer expiry. See [appointment rules and configuration](APPOINTMENT_ENGINE.md).

## Health API

Use a second PowerShell window for the checks.

```powershell
curl.exe -i http://localhost:8080/api/v1/health
docker compose exec postgres psql -U healthbridge -d healthbridge -c "TABLE flyway_schema_history"
```

If you changed the PostgreSQL user or database name in `.env`, use those values for `-U` and `-d`.

`GET /api/v1/health` returns HTTP 200 when the application and its PostgreSQL connection are healthy. Database unavailability results in HTTP 503. Core's Flyway migrations currently run through version 13. Administrator System Operations reports Redis, RabbitMQ and private object storage separately.

To shut down, stop Java with Ctrl+C and run `docker compose down`. The named PostgreSQL volume retains data between runs.

## What the files do

| File | Purpose |
| --- | --- |
| `backend/pom.xml` | Configures Java 21 compilation, dependencies, and the plugin that builds the runnable Spring Boot JAR. |
| `backend/mvnw.cmd`, `backend/mvnw`, `backend/.mvn/wrapper/maven-wrapper.properties` | Windows and Unix launchers and their Maven version configuration. |
| `docker-compose.yml` | Starts local PostgreSQL, Redis, RabbitMQ and MinIO with loopback ports and named volumes for durable data. |
| `compose.release.yaml` | Starts isolated release containers with a static web server, private networks and optional Caddy TLS. |
| `.env.example` and `.gitignore` | Show the local settings and keep the working `.env`, logs, and generated builds out of Git. |
| `.gitattributes` | Gives the Windows and Unix Maven launchers the line endings their shells expect. |
| `HealthBridgeApplication.java` | Starts Spring Boot. Its package establishes the root that Spring scans for components. |
| `package-info.java` files | Document the responsibility of each planned feature package. |
| `application.yml` | Maps environment variables into the data source and HTTP port, and exposes Actuator health at `/api/v1/health`. |
| `backend/core-service/src/main/resources/db/migration/` | Incremental Flyway migrations for identity, discovery, appointments, and notifications. |
| `backend/core-service/src/main/java/com/healthbridge/appointment/` and `frontend/src/appointment/` | Appointment transactions, scheduling, REST APIs, and the patient, doctor, and administrator views. |
| `frontend/src/App.tsx` and `styles.css` | Define the landing page, responsive layout, and navigation. |
| `frontend/src/health/` | Fetches and validates the Actuator response, refreshes status with TanStack Query, and renders loading, healthy, degraded, and connection-error states. |
| `frontend/vite.config.ts` | Builds React and Tailwind assets and forwards local API requests to Spring Boot. |
| `AGENTS.md` and `docs/ARCHITECTURE.md` | Capture development conventions, the proposed schema and APIs, and the staged implementation plan. |
