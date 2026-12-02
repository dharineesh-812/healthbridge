# HealthBridge

HealthBridge is a healthcare coordination platform for verified provider discovery and consultation booking. Patients can search doctors and hospitals, compare care preferences, book or reschedule appointments, and join a slot's waiting list. Doctors and administrators manage appointments alongside existing account and provider workflows. See the [development guide](AGENTS.md) and [project status](docs/PROJECT_STATUS.md).

| Stage | Implemented features |
| --- | --- |
| 1. Identity | Patient, doctor, and researcher accounts, role-specific profiles, administrator verification, BCrypt passwords, JWT access tokens, and rotating refresh cookies. |
| 2. Discovery | Verified hospitals and doctors, specialty and affiliation management, recurring consultation schedules and leave, provider filters, and explained preference matching. |
| 3. Appointments | Rolling slot publication, transactional booking, cancellation and rescheduling, FIFO waiting lists, role-specific appointment views, and in-app notifications. |

The backend is a modular monolith targeting Java 21. It uses Spring Boot, Spring Security, Spring Data JPA, Spring JDBC, Flyway, and PostgreSQL 17. React, TypeScript, Vite, Tailwind CSS, Axios, and TanStack Query power the frontend. In development, Vite forwards same-origin API requests to Spring Boot. PostgreSQL owns the booking constraints and transaction state. See the [architecture overview](docs/ARCHITECTURE.md).

## Run locally on Windows

### Accounts

Use **My account** on the landing page to sign in. Choose **Create an account** for patient, doctor or researcher registration. Doctors and researchers can edit their profiles while awaiting review. Administrators review credentials under **Verification queue** and manage account access under **All accounts**.

For local administrator provisioning, set `HEALTHBRIDGE_ADMIN_EMAIL` and `HEALTHBRIDGE_ADMIN_PASSWORD` in the ignored root `.env` before startup. Use a unique password of at least 12 characters and at most 72 UTF-8 bytes. Startup creates the administrator once. An existing public account cannot be promoted by setting its email here. After provisioning, the two values can be removed if the password is stored separately.

The startup script generates a persistent local JWT signing key. Manual deployments must supply `HEALTHBRIDGE_JWT_SECRET` as base64-encoded random bytes (at least 32 bytes). Access tokens last ten minutes. Refresh JWTs use a rotating, server-tracked HttpOnly cookie scoped to the authentication API. Secure cookies default on. The loopback development script configures HTTP locally. For POST, PUT, PATCH and DELETE requests, obtain a token with `GET /api/v1/auth/csrf`, retain the cookie and send the returned token in the `X-XSRF-TOKEN` header. Swagger UI is available at `/swagger-ui/index.html` on the backend.

Install a Java 21 JDK, Docker Desktop with Linux containers enabled, and Node.js 22.18+ from the 22 LTS line or Node.js 24 or newer. If another Java version is on your `PATH`, set `JAVA_HOME` to your Java 21 JDK. Start Docker Desktop, then run these commands from PowerShell in the project folder.

```powershell
.\start-dev.ps1
# When finished
.\stop-dev.ps1
```

The startup script starts PostgreSQL with Compose when the configured local port is free. It creates an ignored `.env` with a generated development password on first startup if needed. It builds Spring Boot with Maven Wrapper, installs frontend dependencies from the npm lockfile if needed, and waits for the direct and proxied health checks to report `UP`. It opens `http://127.0.0.1:5173` in your default browser. Pass `-NoBrowser` to skip opening the browser.

Copy `.env.example` to `.env` and set `POSTGRES_PASSWORD` before starting if you want to supply your own local settings or connect to an existing PostgreSQL instance. Use plain `KEY=value` entries. Keep the password that matches your existing database. You can set `POSTGRES_PORT` or `SERVER_PORT` to use a different port. The script points Vite at the configured backend port. Spring Boot and Vite listen on loopback when launched by the script.

Run `start-dev.ps1` again to reuse healthy services it already started. To restart after a configuration change, run `stop-dev.ps1` followed by `start-dev.ps1`. Shutdown stops the recorded Java and Vite processes and any PostgreSQL container the script started. It leaves the PostgreSQL volume in place. Backend and frontend logs are in `.dev-runtime/`.

### Try appointment booking with synthetic data

1. Set `HEALTHBRIDGE_DEV_SEED=true` in the ignored root `.env` and start the app. The development profile adds **Dr. Mira Example** and **Example Community Hospital** with a Monday schedule. Use example names and `example.test` addresses for manually registered accounts.
2. Register a patient and sign in. Search for the synthetic doctor under **Find doctors**, open the doctor details, and select **Book Appointment** at the hospital. Choose a published date, time, and consultation mode, then review and confirm.
3. Use **My appointments** to reschedule or cancel. To try a waiting list offer, use a second patient to join an occupied slot, cancel from the original patient, then accept the offer from the second patient's **Waiting list**.
4. Sign in as the locally provisioned administrator using the credentials from your ignored `.env`. To try the doctor dashboard, register a synthetic doctor, approve the doctor, approve their hospital affiliation, and add a recurring schedule. For immediate slot generation call `POST /api/v1/admin/appointment-slots/generate` as administrator or wait for the scheduler.

Default browser URLs are `http://127.0.0.1:5173`, `http://127.0.0.1:8080/api/v1/health`, and `http://127.0.0.1:8080/swagger-ui/index.html`. Your `.env` controls the backend and PostgreSQL ports.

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
.\mvnw.cmd clean verify
java '-Duser.timezone=UTC' -jar target/healthbridge-0.1.0-SNAPSHOT.jar
```

Maven Wrapper downloads the pinned Maven distribution on its first run. Maven compiles the Java sources and packages a runnable JAR with its dependencies. Both startup methods use UTC for the local JVM so JDBC sends a time zone that PostgreSQL accepts even when Windows supplies a legacy alias. Flyway applies any pending migrations before the application is ready.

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
npm.cmd run build
npm.cmd run preview
```

The build type-checks TypeScript and writes the optimized site to `frontend/dist`. For live browser regression tests, start the stack with local administrator credentials, then run `node e2e/identity.mjs`, `node e2e/discovery.mjs`, and `node e2e/appointments.mjs` from `frontend` with Chrome installed. The browser tests create uniquely named synthetic records in the development database. `mvnw.cmd verify` uses separate PostgreSQL Testcontainers databases for backend tests.

## Booking verification and limits

The PostgreSQL concurrency suite ran 100 simultaneous booking requests from distinct patients. One request returned HTTP 201, 99 returned HTTP 409, PostgreSQL recorded one active appointment, and the slot ended `BOOKED`. Twelve concurrent requests with the same patient, payload, and idempotency key all returned the original successful response and produced one appointment.

Rescheduling keeps the same doctor and hospital affiliation. The local fee currency is INR, and video consultations require a separate conferencing service. The waiting list displays status and offer expiry. See [appointment rules and configuration](docs/APPOINTMENT_ENGINE.md).

## Health API

Use a second PowerShell window for the checks.

```powershell
curl.exe -i http://localhost:8080/api/v1/health
docker compose exec postgres psql -U healthbridge -d healthbridge -c "TABLE flyway_schema_history"
```

If you changed the PostgreSQL user or database name in `.env`, use those values for `-U` and `-d`.

`GET /api/v1/health` returns HTTP 200 with `{"status":"UP"}` when the application and its PostgreSQL connection are healthy. If the database becomes unavailable it returns HTTP 503 with `{"status":"DOWN"}`. Flyway applies versions 1 through 7, including appointment tables, qualifications, and doctor-wide leave.

To shut down, stop Java with Ctrl+C and run `docker compose down`. The named PostgreSQL volume retains data between runs.

## What the files do

| File | Purpose |
| --- | --- |
| `pom.xml` | Configures Java 21 compilation, dependencies, and the plugin that builds the runnable Spring Boot JAR. |
| `mvnw.cmd`, `mvnw`, `.mvn/wrapper/maven-wrapper.properties` | Windows and Unix launchers and their Maven version configuration. |
| `compose.yaml` | Starts local PostgreSQL, publishes its port on loopback, checks readiness, and keeps its data in a named volume. |
| `.env.example` and `.gitignore` | Show the local settings and keep the working `.env`, logs, and generated builds out of Git. |
| `.gitattributes` | Gives the Windows and Unix Maven launchers the line endings their shells expect. |
| `HealthBridgeApplication.java` | Starts Spring Boot. Its package establishes the root that Spring scans for components. |
| `package-info.java` files | Document the responsibility of each planned feature package. |
| `application.yml` | Maps environment variables into the data source and HTTP port, and exposes Actuator health at `/api/v1/health`. |
| `src/main/resources/db/migration/` | Incremental Flyway migrations for identity, discovery, appointments, and notifications. |
| `src/main/java/com/healthbridge/appointment/` and `frontend/src/appointment/` | Appointment transactions, scheduling, REST APIs, and the patient, doctor, and administrator views. |
| `frontend/src/App.tsx` and `styles.css` | Define the landing page, responsive layout, and navigation. |
| `frontend/src/health/` | Fetches and validates the Actuator response, refreshes status with TanStack Query, and renders loading, healthy, degraded, and connection-error states. |
| `frontend/vite.config.ts` | Builds React and Tailwind assets and forwards local API requests to Spring Boot. |
| `AGENTS.md` and `docs/ARCHITECTURE.md` | Capture development conventions, the proposed schema and APIs, and the staged implementation plan. |
