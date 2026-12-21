# Operations and recovery

## Health and triage

- Check `/readyz` at the frontend and `/api/v1/health/readiness` for database readiness. The administrator System Operations page separately shows Redis, RabbitMQ, storage, job states and outbox age. Check service state with `docker compose --env-file .env.release -f compose.release.yaml --profile tls ps`.
- Redis degradation can fall back to PostgreSQL. Rate limits use the policy described in the [cache guide](CACHING_ARCHITECTURE.md). Restore Redis connectivity and watch cache misses and fallback activity.
- RabbitMQ degradation leaves committed outbox events in PostgreSQL. Restore the broker first, confirm the pending count decreases, and review any tracked dead letters. Use replay after validating the failed operation and its present business state. [Replay guide](RETRY_AND_DLQ.md)
- MinIO degradation affects file and aggregate-object operations. Keep the bucket private, inspect credentials and bucket health, and confirm that a controlled authorized retrieval succeeds after recovery.

## Backup and restore

Keep backups encrypted and off the VPS. For a coordinated backup stop incoming writes and wait for the outbox to drain, then capture a PostgreSQL custom-format `pg_dump` and copy both private object prefixes using a backup-only S3 or MinIO account. Run `pg_dump` inside the database container with the configured database user and database. Use binary-safe shell redirection or `docker cp` for the output, especially on Windows PowerShell. Save a checksum and release ID for both snapshots. A VPS snapshot can supplement the logical backup.

Restore first into a separate PostgreSQL database and private bucket. Restore the PostgreSQL dump with `pg_restore --exit-on-error` and restore object keys before starting the backend. Validate Flyway, record download grants, research export denial after revocation, notification deduplication and admin health against synthetic fixtures. Schedule periodic restore drills before public operation.

The Stage 8 loopback drill restored a custom-format PostgreSQL dump into a disposable, network-isolated database container. It recovered all 12 successful Flyway rows and the single synthetic preview account. The drill covered PostgreSQL only.

RabbitMQ's named volume keeps durable queues and persistent messages on the same broker with the same hostname. Quiesce publishers and stop the broker before taking a consistent volume snapshot. Recover service credentials and vhost configuration from the secret store. Restoring only PostgreSQL after a broker volume loss may require audited reconciliation of published outbox rows against completed effects. Redis is disposable. After a reset its cached data and in-memory rate counters repopulate, while PostgreSQL remains authoritative.

## Stage 8 data migration for an existing release

New installations create `healthbridge-release_postgres-alpine-data` and `healthbridge-release_silo-data`. Existing installations previously used `healthbridge-release_postgres-data` and `healthbridge-release_minio-data`. Keep the original volumes and a coordinated backup until the new release is verified. Switching the PostgreSQL base distribution requires a logical restore because the libc and collation implementation can differ.

1. Quiesce the existing application, drain pending events and stop the frontend, ingress and backend. Use the old running PostgreSQL container to create a custom-format dump with `pg_dump -Fc`, using its configured database name and user. Validate the archive using `pg_restore -l`. Record successful Flyway rows and aggregate application table counts, and copy the archive out of the container to encrypted backup storage.
2. Stop the old object-store server and create a new `healthbridge-release_silo-data` volume. Mount the old volume read-only and the new volume separately in a temporary container. Confirm the destination is empty, copy `/source/.` into `/target/` using `cp -a`, then compare the file counts and contents with a read-only `diff -qr` from an Alpine helper. Leave the old volume intact. Silo retains MinIO's storage format and supports the existing S3 endpoint. [Compatibility and migration](https://github.com/pgsty/silo)
3. Using the new Compose manifest and approved image tags, start only `postgres` with `up -d --no-build --wait postgres`. The new data volume must hold a fresh database. Copy the saved dump to that container and run `pg_restore --exit-on-error --no-owner --no-privileges` against the configured empty database. Compare the restored counts with the original. Verify Flyway, and check any locale-sensitive application ordering and indexes after the distribution change.
4. Start the new storage server and initializer, then the complete stack. Verify bucket privacy, scoped credentials, sample document and research-object reads, readiness and authenticated smoke tests before opening access. Once the migration is verified, create the host-local `$HOME/healthbridge/.stage8-storage-migration-verified` marker for future delivery runs. The delivery script checks this marker and the new volumes whenever legacy release volumes are present.
5. For rollback before admitting new writes, stop the new application and use the previous manifest and preserved original volumes. After new writes, take a new coordinated backup and reconcile changes through a reviewed logical migration before switching back.

## Release rollback

Keep the previous release manifest and its versioned images. For an application rollback, validate backward schema compatibility, then run the previous release with the same `-p healthbridge-release` project name and existing volumes. Verify readiness and perform authenticated smoke checks. If a migration is incompatible, restore the coordinated backups into separate infrastructure and switch service traffic only after reviewing data loss implications. Flyway migrations remain forward-only. Production credentials should be recovered from the secret store and rotated after suspected disclosure.
# Two-service operations

For the split candidate, monitor OAuth readiness at `/actuator/health/readiness`, Core readiness at `/api/v1/health/readiness`, and both through the frontend `/oauth-readyz` and `/readyz`. Check MySQL identity outbox pending counts, PostgreSQL identity versions, queue depth and dead-letter queue counts after broker recovery. Inspect only bounded diagnostic logs and avoid logging tokens or patient details. See [failure recovery](FAILURE_RECOVERY.md).

Start and stop an isolated project using `scripts/start-two-service.ps1` and `scripts/stop-two-service.ps1` with the same private environment file and project name. The stop script retains containers and persistent volumes. Restore existing installations through the guarded [migration procedure](DATABASE_MIGRATION.md).
