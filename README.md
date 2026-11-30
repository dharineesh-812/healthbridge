# HealthBridge

HealthBridge is a healthcare coordination platform. The current app includes a public React landing page and a live system status panel backed by Spring Boot Actuator and PostgreSQL. The [development guide](AGENTS.md) and [architecture](docs/ARCHITECTURE.md) describe the prerequisites and plan for provider discovery.

## Run locally on Windows

Install a Java 21 JDK and Docker Desktop with Linux containers enabled. Start Docker Desktop, then run these commands from PowerShell in the project folder.

```powershell
java -version
docker compose version
Copy-Item .env.example .env
```

Set `POSTGRES_PASSWORD` in `.env`. Use plain `KEY=value` entries for the local file. Compose and the application both read it from the project folder. Operating-system environment variables can override the file. If port 5432 is already in use, change `POSTGRES_PORT` in the same file.

```powershell
docker compose config --quiet
docker compose up -d --wait
.\mvnw.cmd clean verify
java -jar target/healthbridge-0.1.0-SNAPSHOT.jar
```

Maven Wrapper downloads the pinned Maven distribution on its first run. Maven compiles the Java sources and packages a runnable JAR with its dependencies. When the application starts, it connects to PostgreSQL and Flyway applies any pending migrations before the application is ready.

## Run the frontend

With the backend running, open another PowerShell window in the project folder. Use Node.js 22.18+ from the 22 LTS line or Node.js 24 or newer.

```powershell
cd frontend
npm.cmd ci
npm.cmd run dev
```

Open the local URL printed by Vite, usually `http://localhost:5173`. Use **System status** to see the API result and **Refresh status** to recheck it. The care discovery section describes planned capabilities.

Vite sends same-origin `/api` calls to `http://127.0.0.1:8080`. If Spring Boot uses a different port, copy `frontend/.env.example` to `frontend/.env`, update `HEALTHBRIDGE_API_TARGET`, and restart Vite. For a deployment, serve `frontend/dist` and route `/api` to Spring Boot on the same origin.

```powershell
npm.cmd test
npm.cmd run build
npm.cmd run preview
```

The frontend tests exercise the health response contract and status panel behavior, including refresh and recovery from a connection error. The build type-checks TypeScript and writes the optimized site to `frontend/dist`. Preview serves the built assets locally and uses the same API proxy.

## Health API

Use a second PowerShell window for the checks.

```powershell
curl.exe -i http://localhost:8080/api/v1/health
docker compose exec postgres psql -U healthbridge -d healthbridge -c "TABLE flyway_schema_history"
```

If you changed the PostgreSQL user or database name in `.env`, use those values for `-U` and `-d`.

`GET /api/v1/health` returns HTTP 200 with `{"status":"UP"}` when the application and its PostgreSQL connection are healthy. After a successful startup, if the database becomes unavailable, the endpoint returns HTTP 503 with `{"status":"DOWN"}`. The response contains the overall status only. On a fresh database, the Flyway history shows successful migration version `1`.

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
| `V1__initialize_flyway.sql` | Creates the first successful entry in Flyway's schema history by executing a simple PostgreSQL statement. Business tables are planned for the identity milestone. |
| `frontend/src/App.tsx` and `styles.css` | Define the landing page, responsive layout, and navigation. |
| `frontend/src/health/` | Fetches and validates the Actuator response, refreshes status with TanStack Query, and renders loading, healthy, degraded, and connection-error states. |
| `frontend/vite.config.ts` | Builds React and Tailwind assets and forwards local API requests to Spring Boot. |
| `AGENTS.md` and `docs/ARCHITECTURE.md` | Capture development conventions, the proposed schema and APIs, and the staged implementation plan. |
