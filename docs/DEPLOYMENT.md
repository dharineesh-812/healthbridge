# Stage 8 deployment

The recommended student option is the loopback release preview. If a public portfolio URL is needed, the proposed target is an x86 Hetzner CX33 VPS in the EU running the release Compose stack with Caddy and a single same-origin application URL. The locally verified release candidate satisfies the image security gate. Public cloud rollout requires successful GitHub CI on the approved commit, separate hosting approval and account access. Use synthetic fixtures for all options. [Final candidate security findings](SECURITY.md#stage-8-remediation-candidate)

## Cost comparison

Prices checked on 18 December 2026. INR estimates use rounded planning rates of ₹99/EUR and ₹92/USD. Actual exchange rates, taxes, domain registration, off-host backups and provider-specific usage charges may vary.

| Option | Monthly estimate | Operational details |
| --- | --- | --- |
| Local Docker Compose | ₹0 hosting subscription | Uses the existing machine. Spring Boot background work and scheduled tasks run while the stack is up. Use this for the full writable demo. |
| Hetzner CX33 EU | €10.69 with IPv4 and optional server backups, about **₹1,060/month** | 4 shared vCPU, 8 GB RAM and 80 GB local disk. The complete stack shares one host. Confirm orderable regional capacity before approval. The listed CPX32 fallback is €35.49 compute, or about ₹4,270 with IPv4 and 20% backups. [Compute pricing](https://docs.hetzner.com/general/infrastructure-and-availability/price-adjustment/) · [IPv4 prices](https://docs.hetzner.com/general/infrastructure-and-availability/ipv4-pricing/) · [Backup billing](https://docs.hetzner.com/cloud/billing/faq/) |
| Oracle Cloud Always Free | **₹0/month** within allowance | A1 Arm allowance is 1,500 OCPU-hours and 9,000 GB-hours monthly (roughly 2 OCPUs and 12 GB continuously), subject to capacity and idle-instance reclamation. Requires an Arm image build and complete compatibility and recovery verification. [Always Free resources](https://docs.oracle.com/en-us/iaas/Content/FreeTier/freetier_topic-Always_Free_Resources.htm) |
| DigitalOcean Basic | $48 compute + $9.60 weekly backups, about **₹5,300/month** | 4 vCPUs, 8 GiB RAM, 160 GiB SSD. Supports the same single-host Compose design. [Droplet pricing](https://www.digitalocean.com/pricing/droplets) |
| Managed components | About $64/month, or **₹5,890/month**, before database storage, broker or object-store overages | Render 2 GB application compute ($25), 1 GB PostgreSQL compute ($19), and 1 GB Key Value ($20). Use an always-on paid app for consumers and timers. Render's free web service sleeps after 15 minutes and free Postgres expires after 30 days. CloudAMQP Little Lemur has development limits and idle removal. R2 Standard includes 10 GB-month of storage within its free tier. Managed RabbitMQ and object storage need credential, TLS, recovery and private-object compatibility tests. [Render pricing](https://render.com/pricing) · [Render free limits](https://render.com/docs/free) · [Broker plans](https://www.cloudamqp.com/plans/) · [Object pricing](https://developers.cloudflare.com/r2/pricing/) |

## Loopback release preview

This Compose project has separate volumes from the regular Windows development app. Run the following from the repository root in a Bash-compatible shell, or use the same single-line commands in PowerShell. The synthetic credentials generator refuses to replace an existing file.

```sh
node scripts/make-preview-env.mjs .env.release
docker compose --env-file .env.release -f compose.release.yaml config --quiet
docker compose --env-file .env.release -f compose.release.yaml --profile tls build backend frontend minio postgres redis rabbitmq tls
docker compose --env-file .env.release -f compose.release.yaml up -d --no-build --wait --wait-timeout 240
node scripts/verification/smoke-release.mjs http://127.0.0.1:18080
```

Use `--profile tls` for the Caddy service. With `HEALTHBRIDGE_PUBLIC_URL=https://localhost`, Caddy issues a local certificate. Pass its root explicitly to the test client or use the browser harness's loopback-only local CA option. Environment variables `HEALTHBRIDGE_HTTP_PORT` and `HEALTHBRIDGE_HTTPS_PORT` let the preview use other host ports. Use `scripts/start-dev.ps1 -Legacy` and its documented synthetic fixture flags for a writable legacy demo with medical and research flows.

## Approval and host setup

The configuration inventory is in [`.env.release.example`](../.env.release.example). It includes the public HTTPS origin and release profiles, PostgreSQL, Redis and RabbitMQ passwords, MinIO root and application credentials, JWT signing and insurance-policy encryption keys, bootstrap administrator credentials and HTTPS bind address. The deployment workflow also needs GHCR access where applicable, the SSH host, account and private key, verified SSH host key and public URL in the protected GitHub environment. Keep credential values outside the repository.

1. Approve the reviewed Git changes before commit and push. Confirm the exact commit passes required GitHub CI and the publication scan on every commit-tagged image.
2. Approve the VPS and recurring budget, provider account, public hostname and DNS changes, and public exposure. Required access comprises a Hetzner Cloud account, DNS management, the existing GitHub repository, and an isolated deployment SSH key and host-key fingerprint. Confirm GitHub Environment `portfolio` supports and has a required reviewer for the chosen repository plan.
3. On the VPS install Docker Engine and Compose. Keep host SSH restricted and target only the reviewed user. Expose 80 and 443 for Caddy after authorization. Keep infrastructure ports within Docker. Configure `~/healthbridge/.env.release` with mode `0600`, the exact HTTPS origin, private bootstrap credentials, independent secrets, and local storage limits. Configure scoped GHCR pull access on the host if the images are private.
4. Use a new database and private bucket. Approve only synthetic fixtures and controlled demonstration accounts. The delivery script forces `production,portfolio` for public operation. Set the host public bind only after the firewall, DNS and backup plan are ready. Keep the administrator credentials private and provision them one time.
5. Dispatch **Release HealthBridge portfolio** after the exact main-branch SHA passes CI. The workflow packages and scans seven commit-tagged images before publication and gates the SSH rollout through the `portfolio` environment. It validates the pinned host key, uses the private host settings and waits for Compose services before checking the public HTTPS URL. Run the authenticated post-deployment checklist after public reachability. Existing installations must complete the documented data migration before rollout. [Operations and rollback](OPERATIONS_RUNBOOK.md)

```mermaid
flowchart LR
  Change[Reviewed commit] --> CI[Java, React, isolated Compose and scans]
  CI --> Match[Successful CI on the exact main SHA]
  Match --> GHCR[Commit-tagged backend, frontend and storage images]
  GHCR --> Gate[Protected portfolio environment]
  Gate --> VPS[SSH rollout to the VPS]
  VPS --> Smoke[HTTPS, SPA, API and readiness verification]
```

The public demo uses private Docker data networks and persistent volumes on a single host. The release sets a default backend container limit of 1,250 MB and reserves additional memory for PostgreSQL, Redis, RabbitMQ, MinIO and ingress. A practical VPS baseline is 8 GB RAM to accommodate these services, the OS and maintenance work. The paid VPS runs consumers and timers continuously, but host maintenance can interrupt the whole stack. Oracle's free allowance includes 200 GB combined block storage and five volume backups. Its idle reclamation and Arm compatibility checks make it a conditional alternative. Managed services add network dependencies and configuration complexity but can isolate individual failures. The managed option needs a dedicated compatibility review for provider storage semantics, network routes and AMQP TLS. Provider backups supplement an encrypted PostgreSQL dump and object backup. [Recovery runbook](OPERATIONS_RUNBOOK.md)
# Two-service candidate workflow

The independently packaged OAuth and Core services are available in `compose.two-service.yaml` alongside the base Compose infrastructure. For local rehearsal prepare a private environment file with database credentials, MySQL root and service credentials, OAuth issuer, exact redirect URI, a protected RSA PKCS12 signing key, independent client and introspection secrets, and the existing insurance encryption key. Use an isolated project name and unused host ports. For existing data follow [the migration procedure](DATABASE_MIGRATION.md).

```powershell
.\scripts\start-two-service.ps1 -EnvironmentFile .dev-runtime\split-preview.env
.\scripts\stop-two-service.ps1 -EnvironmentFile .dev-runtime\split-preview.env
```

Generate fresh local rehearsal credentials with `node scripts/make-two-service-env.mjs .dev-runtime/split-preview.env`. On Linux, give container group 10001 read access to the generated PKCS12 file with mode 0640. Retain the key and its password with protected backups.

For a production preview, combine the two local manifests with `compose.two-service.release.yaml`, supply `HEALTHBRIDGE_PUBLIC_URL` as the canonical HTTPS origin, and set the corresponding OAuth and Core image references to the reviewed commit-tagged images. The release overlay keeps databases and service ports private and exposes the TLS edge on loopback by default. A public bind requires the approved hostname, TLS certificate and deployment configuration.

```powershell
docker compose -p healthbridge-split-release --env-file .dev-runtime/split-release.env -f docker-compose.yml -f compose.two-service.yaml -f compose.two-service.release.yaml --profile identity --profile medical --profile reliability --profile two-service config --quiet
docker compose -p healthbridge-split-release --env-file .dev-runtime/split-release.env -f docker-compose.yml -f compose.two-service.yaml -f compose.two-service.release.yaml --profile identity --profile medical --profile reliability --profile two-service up -d --no-build --wait --wait-timeout 240
```

The manual publishing workflow can build and scan the two service images and the split frontend on an approved main commit. Automated host rollout is available for the legacy rollback configuration. The separate split cutover requires explicit approval after verification of the migration, backup and production runtime.
