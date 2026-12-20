# Identity events

The durable topic exchange `healthbridge.identity.v1` transports identity creation and status changes. Events contain the event ID, stable identity UUID, normalized email, role, status and identity version. Password hashes and authorization tokens are excluded. The transactional MySQL outbox has publisher leases, confirmed delivery, mandatory routing and bounded exponential retry. Core records event IDs, checks versions and updates PostgreSQL projections in the same transaction. Duplicate and stale deliveries are safe. Poison messages have a dead-letter queue.

Registration can complete while Core is unavailable. New users gain access once their projection is present. The frontend shows a pending workspace message while synchronization is incomplete.

A validated HTTP `X-Correlation-ID` is preserved in identity outbox payloads and RabbitMQ correlation headers. Core validates matching message correlation identifiers when supplied and restores the ID to its logging context during projection processing. Sensitive introspection forwards the existing Core request correlation ID. A local HTTPS registration verified the same request ID in the MySQL outbox and successful delivery to PostgreSQL.
