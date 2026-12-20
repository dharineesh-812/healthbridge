
# Retries and dead letters

Transient consumer failures republish to a confirmed delay queue with the same event ID. The delay defaults are 5 seconds, 30 seconds and 2 minutes. Retry exhaustion and permanent validation failures reject the work message to its dead-letter queue. A retry publication that cannot be confirmed also rejects the original to the dead-letter queue for investigation. The application records safe failure metadata when PostgreSQL is available. The broker retains the copy if database recording is unavailable.

```mermaid
flowchart LR
  Work[Durable work queue] --> Check{Envelope and processing}
  Check -->|Success| Ack[Commit then acknowledge]
  Check -->|Transient| Delay[Confirm delayed retry]
  Delay --> Work
  Check -->|Invalid or exhausted| DLQ[Dead-letter queue]
  DLQ --> Review[Administrator reviews metadata]
  Review -->|Still eligible| Outbox[Replay original event ID]
```

Dead-letter messages expire after seven days and are capped at 10,000 per consumer locally. The dashboard reports broker queue depth separately from unresolved PostgreSQL failure records. Replaying a tracked failure schedules the original outbox ID and retains successful consumer markers. The broker dead-letter copy may remain until expiry. Replay validates the current action, scope and status. It rejects already processed or stale work. The operation writes a durable audit row with the administrator and correlation ID.
