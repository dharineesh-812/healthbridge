# Verification and release checks

Use Java 21, Docker with Linux containers, and Node 22.18 or newer in the 22 LTS line. From PowerShell run `docker compose build minio` if the custom image is absent. Then run `backend/mvnw.cmd -f backend/pom.xml test` while the development application is running, or `backend/mvnw.cmd -f backend/pom.xml verify` while the development backend is stopped. PostgreSQL, Redis, RabbitMQ and the medical/research storage tests use isolated Testcontainers. In `frontend`, run `npm.cmd ci`, `npm.cmd run lint`, `npm.cmd test`, `npm.cmd run build`, and `npm.cmd audit`.

| Scenario | Verification entry point |
| --- | --- |
| Appointment correctness | `AppointmentIntegrationTest` covers 100 distinct patient requests to the same slot and concurrent idempotent retries. `e2e/appointments.mjs` covers both clinical and patient workflows, including the wait-list offer. |
| Medical and research authorization | `MedicalRecordIntegrationTest`, `ResearchIntegrationTest`, `ResearchPrivacyTest`, and the browser flows `e2e/medical-records.mjs` and `e2e/research.mjs`. |
| Infrastructure failure | `Stage7IntegrationTest` covers atomic events, Redis fallback, failover, duplicate delivery, retries, failure recording and replay. On the dedicated development stack, the optional `HEALTHBRIDGE_SIMULATE_STAGE7_OUTAGES=1` and `HEALTHBRIDGE_SIMULATE_STAGE7_RESTART=1` checks exercise real Compose services. `HEALTHBRIDGE_SIMULATE_STAGE8_STORAGE_OUTAGE=1` adds authorization and byte recovery checks to `e2e/medical-records.mjs` while briefly pausing only local MinIO. |
| Role and journey regressions | `e2e/identity.mjs`, `e2e/discovery.mjs`, `e2e/insurance.mjs` and `e2e/operations.mjs` use synthetic accounts and the actual backend. |
| Accessibility and responsive | `e2e/visual.mjs after` checks desktop and narrow layouts, keyboard focus, mobile drawer controls, and selected axe-core WCAG A/AA rules. The scans cover automated rules. Keyboard and touch behavior have separate assertions. |
| Release smoke | `node scripts/verification/smoke-release.mjs http://127.0.0.1:18080` checks the production web server, cache/security headers, SPA routes, readiness and administrator route protection. `frontend/e2e/release.mjs` checks browser authentication, secure cookies and read-only portfolio access against the isolated release. |
| Release image security | `scripts/verification/scan-release-images.sh` accepts a report directory followed by `service=image` arguments. Both CI and publication run Trivy against all seven images and fail on every critical finding or high finding with a published fix. The publication workflow rescans the actual local image tags before pushing them. |
| Latency | See the procedures and measured samples in [performance benchmarks](PERFORMANCE_BENCHMARKS.md). Keep builds and browser sweeps outside measured discovery runs. |

Stage-specific outcomes and pending release gates are recorded in [project status](PROJECT_STATUS.md).
# Two-service verification commands

```powershell
.\backend\mvnw.cmd -f backend/pom.xml -pl oauth-service test
.\backend\mvnw.cmd -f backend/pom.xml -pl core-service test
cd frontend
npm run lint
npm test
npm run build
node e2e/two-service.mjs
```

Set `HEALTHBRIDGE_TEST_TWO_SERVICE=1` for the adapted healthcare browser workflows against the migrated local preview. Use `HEALTHBRIDGE_SPLIT_TEST_URL` to run the split browser smoke against an isolated Docker preview. The actual OAuth MySQL, Core PostgreSQL and browser outcomes are tracked in [project status](PROJECT_STATUS.md). The prior healthcare suite uses the compatibility authentication profile and is complemented by split-authenticated browser coverage.
