# Vercel + Render Deployment Guide (Free-Tier Option A)

This guide documents the ₹0 free-tier deployment preparation for the two-service HealthBridge architecture: React/JavaScript frontend on **Vercel** and two Spring Boot microservices (**OAuth Service** and **Core Service**) on **Render**, backed by external managed free-tier infrastructure.

> Do **not** deploy real patient data or activate paid plans without explicit approval. Use synthetic data only.

## Measured local resource baseline & 512 MB validation

Measured via `docker stats --no-stream` against the production Docker images (`healthbridge-oauth:local` and `healthbridge-core:local`) on `2026-12-28`:

| Service | Untuned Startup RAM (`65%` G1GC) | Tuned 512 MB Startup RAM | Post-Load Peak RAM (512 MB limit) | Headroom on 512 MiB | OOM / Restarts |
| --- | --- | --- | --- | --- | --- |
| `oauth-service` | `370.6 MiB` | `293.7 MiB` (`57.37%`) | `327.0 MiB` (`63.88%`) | `~185 MiB` | `0` / `0` |
| `core-service` | `424.6 MiB` | `320.2 MiB` (`62.54%`) | `371.4 MiB` (`72.55%`) | `~141 MiB` | `0` / `0` |
| `frontend` (Nginx) | `13.37 MiB` | N/A (replaced by Vercel) | N/A | N/A | N/A |

- **Initial tuning catch:** `-XX:MaxMetaspaceSize=112m` triggered `java.lang.OutOfMemoryError: Metaspace` on `oauth-service` during login (`Spring Boot 4` + `Hibernate 7` + `OAuth2 AS`).
- **Final validated JVM flags (`render.yaml`):**
  - `oauth-service`: `-Xms64m -Xmx192m -XX:MaxMetaspaceSize=160m -XX:ReservedCodeCacheSize=48m -XX:+UseSerialGC -Xss512k -Duser.timezone=UTC` (`SERVER_TOMCAT_THREADS_MAX=20`, Hikari pool `4`).
  - `core-service`: `-Xms64m -Xmx192m -XX:MaxMetaspaceSize=192m -XX:ReservedCodeCacheSize=48m -XX:+UseSerialGC -Xss512k -Duser.timezone=UTC` (`SERVER_TOMCAT_THREADS_MAX=20`, Hikari pool `4`, `springdoc` disabled in `production` profile).
- **Verified under hard 512 MB Docker limits:** `verify_auth_e2e.mjs` (6/6 PASS), `verify_js_features.mjs` (12/12 PASS, 0 console/page errors — admin, approval, scheduling, discovery, booking, cancellation, insurance, medical records, research UI, RBAC), and 1.5 MB PDF upload (`1,499,685` bytes -> quarantined cleanly with no scanner configured) + 4.6 MB limit rejection. Zero `OOMKilled` events and zero `OutOfMemoryError` log lines.

## Free-tier feasibility matrix

| Component | Free Provider | Free-Tier Limits | Expiry / Inactivity | Credit Card |
| --- | --- | --- | --- | --- |
| Frontend | Vercel Hobby | Non-commercial/personal only; 100 GB/mo; 120s proxy timeout; 4.5 MB limit on Functions/Middleware | Permanent (pauses on overage) | No |
| OAuth Service | Render Web Service (Free) | 512 MB RAM, ~0.1 CPU, 750 hrs/mo **shared across workspace** | Spins down after 15 min idle (~50s+ cold start) | No (suspends at 5 GB egress) |
| Core Service | Render Web Service (Free) | 512 MB RAM, ~0.1 CPU, 750 hrs/mo **shared across workspace** | Spins down after 15 min idle (~50s+ cold start) | No (suspends at 5 GB egress) |
| MySQL (OAuth) | TiDB Cloud Starter (Serverless) | 25 GiB row storage, 250M RUs/mo, TLS *(Aiven free MySQL is retired)* | Permanent (quota-capped) | No |
| PostgreSQL (Core) | Neon Free *(avoid Render Postgres Free)* | 1 GB/project, 100 CU-hrs/mo, TLS *(Render Postgres Free expires in 30 days)* | Permanent (scales to 0 after 5 min, auto-wakes) | No |
| Redis (Core) | Upstash Redis Free | 250 MB, 500k cmds/mo, 10 GB/mo, TLS *(Render Key Value Free is 25 MB, non-persistent)* | Permanent (persistent) | No |
| RabbitMQ | CloudAMQP Little Lemur | 100 queues (~22 used), 1M msgs/mo, 20 conns, TLS (`5671`) | Idle queues deleted at 28d; instance at 2 mo | No |
| Object Storage | Backblaze B2 Free *(or Cloudflare R2)* | 10 GB storage; B2 gives up to 3× free egress | Permanent | **No** (B2) / **Yes** (R2) |

## Cold-start timeout & session architecture evaluation

- **Core → OAuth timeouts (`CoreSecurity.java`, `SensitiveIdentityCheck.java`):**
  - Local defaults remain `2s` connect / `3s` read / `1` attempt.
  - Render Free overrides via env vars: `HEALTHBRIDGE_OAUTH_CONNECT_TIMEOUT=10s`, `HEALTHBRIDGE_OAUTH_READ_TIMEOUT=20s`, `HEALTHBRIDGE_OAUTH_INTROSPECTION_MAX_ATTEMPTS=2`, `HEALTHBRIDGE_OAUTH_INTROSPECTION_RETRY_DELAY=1500ms`.
  - Retries are bounded (hard-capped `1..3`), apply **only** to transient `ResourceAccessException` or HTTP `502`/`503`/`504`, never retry `4xx`, and **fail closed** (`401` for inactive/mismatched subject, `503` if unavailable).
- **Redis-backed Spring sessions evaluation:**
  - `oauth-service` intentionally has **no** Redis dependency today. Adding `spring-session-data-redis` + Lettuce/Netty would add ~40–70 MiB RAM on an already tight 512 MB instance, couple OAuth login to external Redis command quotas, and require custom Spring Security 7 Jackson mixins for `OAuth2AuthorizedClient` / `SavedRequest`.
  - **Decision for Option A:** Keep `HttpSessionOAuth2AuthorizedClientRepository` (in-memory sessions). Every Render 15-min idle spin-down requires browser re-authentication. Revisit Redis/JDBC sessions only after upgrading RAM above 512 MB.
- **OAuth callback ownership:** `OAuthSecurity.java` (`@Order(2)`) owns `/login/oauth2/code/*` and `/oauth2/authorization/**`. `frontend/vercel.json` routes those exact paths (plus `/api/v1/auth/*` except exact `/api/v1/auth/me` → Core) to **OAuth Service**.

## TiDB Cloud Starter compatibility status

- **Fixed proactively:** `IdentityOutbox.java` replaced `FOR UPDATE SKIP LOCKED` (not natively enforced in TiDB v8.5) with an atomic conditional lease `UPDATE ... WHERE id=? AND published_at IS NULL AND next_attempt_at<=CURRENT_TIMESTAMP(6) AND (lease_until IS NULL OR lease_until < CURRENT_TIMESTAMP(6))`. Verified with `OAuthIntegrationTest` against MySQL 8.4 Testcontainers.
- **Must be tested live against your TiDB Cloud Starter cluster before going live:**
  1. Flyway `V1`–`V3` execution (including `CHAR(36) ascii_bin`, `utf8mb4_bin`, `JSON`, `TIMESTAMP(6)`, `blob` columns in `oauth2_authorization`).
  2. `CHECK` constraint enforcement (`SET GLOBAL tidb_enable_check_constraint = ON;` if disabled by default).
  3. Foreign key enforcement on `identity_outbox`.
  4. Registration, concurrent outbox lease claiming, and transaction isolation (`REPEATABLE_READ`).

## Remaining free-tier limitations

- **Shared 750 Render hours/mo:** Two free web services stay at ₹0 only if allowed to sleep when idle (continuous 24/7 running exhausts 750 hours in ~15 days).
- **15-min idle spin-down:** Cold starts take ~30–60s+ on `0.1 CPU` and clear in-memory OAuth browser sessions.
- **Upload cap:** Set to `4MB` (`4500KB` request) to stay under Vercel's `4.5 MB` proxy/function ceiling; Core's local default remains `20MB`.
- **External TLS Redis latency:** Templates raise `REDIS_CONNECT_TIMEOUT=3000ms` and `REDIS_COMMAND_TIMEOUT=2000ms` (local default `350ms`).
- **CloudAMQP idle cleanup:** Queues unused for 28 days and instances unused for 2 months are automatically removed.
- **No ClamAV scanner on free tier:** Uploaded medical documents remain `QUARANTINED` unless a scanner is configured separately.

## Generating rotated production secrets (run locally, never commit)

```powershell
# 1. Fresh 2048-bit RSA PKCS#12 keystore (upload to Render Secret File: /etc/secrets/signing.p12)
keytool -genkeypair -alias healthbridge-identity-1 -keyalg RSA -keysize 2048 -validity 365 `
  -dname "CN=HealthBridge Production" -storetype PKCS12 -keystore signing.p12

# 2. Distinct random 64-char hex secrets
node -e "const c=require('crypto'); ['OAUTH_CLIENT_SECRET','INTROSPECTION_SECRET','KEYSTORE_PASSWORD','INSURANCE_POLICY_KEY','ADMIN_PASSWORD'].forEach(k=>console.log(k+'='+c.randomBytes(32).toString('hex')))"
```

## Rollback & safety

- `render.yaml` keeps `autoDeploy: false` until CI and live HTTPS smoke tests pass.
- Roll back Render via **Events → Rollback** and Vercel via **Deployments → Instant Rollback**.
- Never commit `.env*` (except `*.example`), `*.p12`, or `.vercel/`.
