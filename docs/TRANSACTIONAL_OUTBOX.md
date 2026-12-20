
# Transactional outbox

Flyway V12 installs the outbox, notification intents, consumer deduplication, failure and replay audit tables. Business modules enqueue typed identifiers in the same PostgreSQL transaction as their changes. A rollback removes both. Notification text and recipient IDs stay in PostgreSQL intents. RabbitMQ receives a versioned envelope with identifiers and an empty payload.

```mermaid
sequenceDiagram
  participant P as Patient
  participant A as Appointment transaction
  participant DB as PostgreSQL
  participant W as Outbox scheduler
  participant R as RabbitMQ
  P->>A: Book consultation
  A->>DB: Commit appointment, slot, and outbox intent
  A-->>P: Return booking
  W->>DB: Claim bounded batch with skip locked and lease token
  W->>R: Publish persistent event
  R-->>W: Confirm publish and routing
  W->>DB: Update matching unexpired claim
```

The publisher uses short claim transactions and confirmed mandatory publication. It releases database locks before network operations. A claim token protects completion against stale workers. Failures back off exponentially up to three minutes. Exhausted claims require review. The default lease is three minutes, the default batch is eight and the default publication limit is 15 attempts. Published and processed entries are eligible for retention cleanup after at least eight days, with a 30-day default. Unprocessed and unresolved failure entries remain available for recovery.

A crash after acknowledgement but before the outbox update can publish the event again. The delivery model is at least once. Consumers deduplicate each event ID in PostgreSQL, and database-side effects and their deduplication records commit together. The design provides no global ordering guarantee.

See the [Spring AMQP publisher confirmation reference](https://docs.spring.io/spring-amqp/reference/amqp/template.html).
