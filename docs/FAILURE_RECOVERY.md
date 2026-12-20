# Two-service failure recovery

| Failure | Expected behavior |
| --- | --- |
| OAuth unavailable | Already issued access tokens may continue to authenticate while public keys are cached and identity is current. New sign-in and refresh fail. Sensitive operations fail closed. |
| Core unavailable | OAuth login and registration can continue. Healthcare operations are unavailable. |
| RabbitMQ unavailable | Identity changes are durable in the MySQL outbox. Unpublished rows become eligible for retry. |
| MySQL unavailable | Identity changes and OAuth grant issuance fail. |
| PostgreSQL unavailable | Health readiness fails and healthcare operations cannot proceed. |
| Storage unavailable | Private document operations follow existing failure and retry rules. |

The isolated split previews verified broker-outage persistence and recovery, cached-key Core access during an OAuth outage, sensitive-access denial during that outage, and restoration after restart. A MySQL outage returned OAuth readiness HTTP 503 while Core readiness remained HTTP 200, and after restart OAuth returned HTTP 200 again. A duplicate event and a distinct stale event preserved a single projection at its newer identity version. An intentionally invalid payload reached the identity dead-letter queue. See [project status](PROJECT_STATUS.md) for regression evidence.

Review pending identity outbox rows, projection receipts and dead-letter queues after recovery. Replays require a current business-state check and authorized operator action. The original 100-request appointment concurrency suite verifies the preserved transactional implementation through the compatibility authentication profile.
