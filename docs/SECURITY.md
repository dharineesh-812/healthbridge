# Security and privacy

## Two-service security

The primary release uses Spring Authorization Server with Authorization Code and S256 PKCE, RSA signing from a protected PKCS12 key, published JWKS, exact redirect registration, rotating server-held refresh grants and Secure HttpOnly browser sessions under HTTPS. MySQL owns account status, grant revocation, and identity rate limits. Core locally verifies signature, issuer, audience, expiry, scope, account role and projection version. Medical, research and administrator operations requiring current identity authorization use online token activity checks and fail closed when OAuth is unreachable. Account changes enter a transactional MySQL outbox and synchronize to Core through RabbitMQ.

The approved production policy fixes a healthcare account's role at registration or administrator provisioning. A person who needs a different role creates a separate account and completes its applicable verification workflow. The original account retains its resource ownership, clinical records, appointments and consent relationships.

The split release verified all nine image IDs with zero critical and zero fixable-high vulnerabilities at the recorded scan. One upstream storage high finding lacked a published fix. See [OAuth policy](OAUTH2_SECURITY.md), [failure recovery](FAILURE_RECOVERY.md) and [release verification](TWO_SERVICE_RELEASE_VERIFICATION.md).

## Original compatibility release security

HealthBridge uses synthetic data for development, verification, and portfolio demonstrations. Normal production-mode startup disables the Swagger endpoints, rejects the `dev` profile and scanner bypass, and requires secure cookies, an HTTPS origin and deployment secrets. The separate `portfolio` profile limits the public demo to read-only use, with exceptions for authentication and the rate-limited provider match. Keep all writable demonstration journeys on an isolated loopback instance.

| Boundary | Controls and evidence |
| --- | --- |
| Identity | BCrypt with work factor 12, short-lived purpose-bound JWTs, database-backed refresh rotation, and role/status lookup for protected requests. Spring CSRF protects mutations. Both authentication cookies use Secure, HttpOnly and SameSite Strict in the release profile. |
| Requests | DTO validation and parameterized repository queries. Credentialed CORS is opt-in and accepts explicit HTTPS origins only. The ingress overwrites forwarding headers and the backend trusts only its dedicated proxy address. Redis-backed rate limits cover login, registration and selected resource-intensive endpoints. |
| Appointment and insurance | PostgreSQL enforces slot exclusivity and idempotency. Eligibility snapshots are checked against the owner, consultation and current revisions. The simulator masks policy identifiers and uses a separate fingerprint key. |
| Records and files | Private object-store credentials are scoped to medical and research prefixes. The application verifies grant, record, and document state before transfer. Uploads are size- and format-checked and stay quarantined if scanning is unavailable. A public portfolio instance rejects uploads. |
| Research | Researchers receive aggregate bands after active synthetic consent, project-state and release checks. Withdrawing consent invalidates affected datasets and old export tickets in PostgreSQL. Dataset contributor membership stays private. |
| Infrastructure | Redis caches reference data and rate-limit counters. RabbitMQ carries event identifiers and metadata while private notification intent remains in PostgreSQL. Prometheus and System Operations require an administrator. Caddy is the optional TLS entry point. Internal service ports have no release bindings. |

```mermaid
sequenceDiagram
  participant Browser
  participant API
  participant DB as PostgreSQL
  Browser->>API: GET CSRF token, then sign in with token and credentials
  API->>DB: Verify password and active account, persist refresh grant
  API-->>Browser: Short-lived access JWT and scoped HttpOnly refresh cookie
  Browser->>API: Send bearer token on protected request
  API->>DB: Check current account role, status and resource ownership
  Browser->>API: Refresh with cookie and CSRF proof
  API->>DB: Lock and rotate refresh grant
```

The release edge serves a restrictive Content Security Policy. Inline styles remain permitted for React-rendered data visualizations. Only first-party scripts and connections are permitted. The self-hosted database, broker and object store currently form a single failure domain. A dependency audit, application tests and a portfolio release do not establish regulatory compliance or clinical suitability.

## Release scan findings

The following records describe the historical pre-remediation release images. The [final candidate scan results](#stage-8-remediation-candidate) supersede these counts.

- npm audit reported zero vulnerabilities after the frontend changes. Gitleaks reported zero findings across the three committed revisions and a separate snapshot of Git-eligible text files. The worktree scan excluded ignored settings, generated builds and screenshot binaries.
- Trivy identified compatible fixes for Jackson, Netty, the PostgreSQL JDBC driver, the RabbitMQ Java client and Tomcat. The rebuilt backend went from 24 high and eight critical findings to zero high and two critical findings. The rebuilt frontend uses Nginx 1.30.8 and had zero high or critical findings. [Nginx advisories](https://nginx.org/en/security_advisories.html)
- The remaining backend findings are Spring WebMVC `CVE-2026-47884` and `CVE-2026-47890`. HealthBridge uses JSON controllers and has no XSLT view, view-fragment SSE or custom view resolver. Spring rates these advisories Medium and Low under its own scoring, while Trivy classifies both as Critical. Spring's public 3.5 line ended at the current baseline. Keep both findings open for a supported stack upgrade or formal assessment of applicability. [Spring Boot release notice](https://spring.io/blog/2026/06/25/spring-boot-3-5-16-available-now/) · [XSLT advisory](https://spring.io/security/cve-2026-47884/) · [SSE advisory](https://spring.io/security/cve-2026-47890/)
- The existing local MinIO image still has critical findings, including in the bundled Go dependency graph. The preview uses a private Docker network and has no configured OIDC or LDAP STS identity provider. Its isolation is suitable for the local synthetic demonstration. A public release needs a supported, scanned storage image or a tested, separately configured managed S3-compatible service. [MinIO security advisories](https://dl-0.minio.io/security/advisories/)

The local release scan also reported two critical findings in the PostgreSQL image, six in Redis, and eight in the current MinIO image. Caddy and RabbitMQ had no reported critical findings and still had high findings. The CI definition fails on reported critical findings and on fixable high findings. Review compatible, supported base images and dependencies and rerun the isolated release checks before public rollout.

Final verification on 18 December 2026 refreshed the Trivy vulnerability database. The rebuilt backend reported two critical and seven fixable high findings, the frontend zero critical and six fixable high findings, and MinIO eight critical and 145 fixable high findings. The new high findings in the application images concern BusyBox and, for the backend, SQLite runtime libraries. Compatible upstream candidate images were downloaded and scanned separately: PostgreSQL 17 reported two critical and 32 fixable highs, Redis 7.4 zero critical and 13 fixable highs, and RabbitMQ 4.1 zero critical and four fixable highs. All candidates still fail the existing release gate. The Spring 6.2.20 fix for the remaining WebMVC vulnerabilities is available under enterprise support, and public Spring Framework 7 requires a verified framework upgrade. [Spring Enterprise 6.2.20 release notes](https://enterprise.spring.io/projects/spring-framework/6.2.20/)

## Stage 8 remediation candidate

- The backend moved to Spring Boot 4.0.11 and Spring Framework 7.0.12, retaining the existing Jackson 2 JSON contract through Spring Boot's compatibility module. All 55 backend tests passed, including 100 concurrent patient booking requests and private storage and consent workflows. The rebuilt backend image has zero reported high or critical findings.
- The release uses a pinned Silo server and mcli, both built upstream with Go 1.27.5. The maintained MinIO-compatible fork includes the vendor's fixes for CVE-2026-39414. The Trivy scan still reports that advisory as high with no fix because the upstream MinIO module path is retained. Silo's published advisory identifies its completed patch, and HealthBridge's scoped application account does not grant `s3:SelectObjectContent`. The existing scanner policy continues to run without an ignore entry. [Silo advisory ledger](https://silo.pgsty.com/about/security-advisories/)
- The frontend uses an available Nginx package at or above 1.30.9-r0 and upgrades the Alpine runtime packages. PostgreSQL 17 uses the Alpine runtime with its privilege-dropping helper rebuilt from gosu 1.20 source under Go 1.27.5. The Redis 7.4.12 and RabbitMQ 4.1.8 release layers upgrade their respective OS packages. These four images have zero reported high or critical findings in the candidate scan.
- Caddy 2.11.9 is rebuilt with Go 1.27.5, `x/net` 0.65.0, `klauspost/compress` 1.20.2, Smallstep certificates 0.31.0, Smallstep crypto 0.96.1 and Go JOSE 4.1.9. The published Smallstep migration removed the remaining `go-jose/v3` dependency reported by the first scan. The final TLS image has zero reported high or critical findings. [Go JOSE advisory](https://github.com/advisories/GHSA-mgcc-cww5-fp2q)
- The same CI severity test now scans all seven release images and runs again against the exact images built for publication before they are pushed to GHCR. Current public deployment still requires explicit approval and successful GitHub CI.

| Final image | Critical findings | High findings with a published fix | High findings without a published fix in Trivy |
| --- | ---: | ---: | ---: |
| Backend | 0 | 0 | 0 |
| Frontend | 0 | 0 | 0 |
| PostgreSQL | 0 | 0 | 0 |
| Redis | 0 | 0 | 0 |
| RabbitMQ | 0 | 0 | 0 |
| TLS gateway | 0 | 0 | 0 |
| Silo storage | 0 | 0 | 1 |

All seven final candidate images satisfy the original CI gate. The remaining Silo scanner entry is documented above using the fork's security advisory, and remains visible in the report. No ignore rule or severity exception was introduced.

See [medical access](RECORD_ACCESS_CONTROL.md), [research privacy](DATA_PRIVACY.md), [replay boundaries](RETRY_AND_DLQ.md), and [release verification](TESTING.md).
