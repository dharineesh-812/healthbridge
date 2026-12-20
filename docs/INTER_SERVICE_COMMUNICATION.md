# Inter-service communication

The frontend edge routes OAuth endpoints to the OAuth Service and healthcare APIs to Core. OAuth and Core own different databases and communicate through durable RabbitMQ identity events. Core uses JWKS for local JWT validation. Sensitive operations use an OAuth introspection client with bounded connection and read timeouts. Core continues to use its existing durable healthcare outbox.

```mermaid
sequenceDiagram
    Browser->>OAuth: Register email, password, role
    OAuth->>MySQL: Commit identity and outbox row
    OAuth-->>Browser: Registration accepted
    OAuth->>RabbitMQ: Publish versioned identity
    RabbitMQ->>Core: Deliver identity event
    Core->>PostgreSQL: Commit projection and receipt
    Core-->>RabbitMQ: Acknowledge delivery
    Browser->>Core: Complete healthcare profile
```
