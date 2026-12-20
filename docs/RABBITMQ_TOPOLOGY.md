
# RabbitMQ topology

The local development broker binds AMQP and management to loopback. Credentials come from local configuration, and the dedicated virtual host defaults to `healthbridge`. A persistent Compose volume retains broker data under a stable hostname.

| Topic exchange `healthbridge.events` binding | Durable queue | Work |
| --- | --- | --- |
| `notification.#` | `healthbridge.notifications` | Create one in-app notification from a PostgreSQL intent |
| `research.dataset.requested` | `healthbridge.research` | Claim and generate an approved synthetic aggregate |
| `insurance.preauthorization.requested` | `healthbridge.insurance` | Process existing simulated preauthorization |
| `operations.#` | `healthbridge.audit` | Deduplicate optional operational activity |

Each work queue has three delayed retry queues and one dead-letter queue. The `healthbridge.retry` and `healthbridge.dead` exchanges use direct bindings. All exchanges and queues are durable. Application event publication uses persistent messages. Critical audit records remain in their domain transactions.

Version 1 envelopes carry event ID, type, aggregate type, resource ID, applicable aggregate version, UTC occurrence time, correlation ID and optional causation ID. IDs are internal and treated as sensitive. Consumer lookup compares the envelope with its authoritative outbox event. No token, policy number, clinical text, document or dataset content is delivered to the broker.
