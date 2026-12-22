# Two-service failure recovery

| Failure | Expected behavior |
| --- | --- |
| OAuth unavailable | Already issued access tokens may continue to authenticate while public keys are cached and identity is current. New sign-in and refresh fail. Sensitive operations fail closed. |
| Core unavailable | OAuth login and registration can continue. Healthcare operations are unavailable. |
| RabbitMQ unavailable | Identity changes are durable in the MySQL outbox. Unpublished rows become eligible for retry. |
| MySQL unavailable | Identity changes and OAuth grant issuance fail. |
| PostgreSQL unavailable | Health readiness fails and healthcare operations cannot proceed. |
| Storage unavailable | Private document operations follow existing failure and retry rules. |
| Redis unavailable | Core serves reference reads through its bounded fallback and retains database-backed booking and consent checks. |

The isolated split previews verified broker-outage persistence and recovery, cached-key Core access during an OAuth outage, sensitive-access denial during that outage, and restoration after restart. A MySQL outage returned OAuth readiness HTTP 503 while Core readiness remained HTTP 200, and after restart OAuth returned HTTP 200 again. A duplicate event and a distinct stale event preserved a single projection at its newer identity version. An intentionally invalid payload reached the identity dead-letter queue. See [project status](PROJECT_STATUS.md) for regression evidence.

The final architecture review also stopped Core, PostgreSQL and MinIO individually in the existing synthetic HTTP preview. The following results were measured directly against the published readiness endpoints. Each stopped service was restarted before beginning the next check.

| Stopped service | Core during outage | OAuth during outage | After recovery |
| --- | --- | --- | --- |
| Core | No HTTP connection | 200 | Both 200 |
| PostgreSQL | 503 | 200 | Both 200 |
| MinIO-compatible storage | 200 | 200 | Both 200 |

The storage outcome confirms the availability of the readiness endpoints during an isolated storage interruption. The existing medical integration suite covers unavailable or unauthorized document operations. This outage run exercised readiness only. It does not demonstrate uninterrupted infrastructure availability or a production scanner deployment.

Review pending identity outbox rows, projection receipts and dead-letter queues after recovery. Replays require a current business-state check and authorized operator action. The original 100-request appointment concurrency suite verifies the preserved transactional implementation through the compatibility authentication profile.
