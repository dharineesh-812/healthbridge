
# Reference caching and rate limiting

Redis holds bounded JSON read models for verified public doctor and hospital profiles, searches, specializations, and active insurance and medical reference catalogs. Each entry uses a region, PostgreSQL generation, and SHA-256 digest of the request parameters. Cache entries use a concrete target type and never enable polymorphic deserialization. Live slot availability, date-filtered doctor searches, matching requirements, policy identifiers, clinical content, patient data, and access decisions go directly to their existing services.

```mermaid
flowchart LR
  HTTP[Validated reference request] --> G[Read committed PostgreSQL generation]
  G --> R{Redis entry exists}
  R -->|Yes| DTO[Return reference DTO]
  R -->|No or unavailable| Q[Load authoritative read model]
  Q --> W[Write bounded JSON when Redis is available]
  W --> DTO
  Mutation[Committed catalog mutation] --> G
```

The default TTLs are 10 minutes for doctor profiles, 15 minutes for hospital profiles, 2 and 5 minutes for doctor and hospital searches, 60 minutes for specializations, 15 minutes for insurers and plans, and 30 minutes for record categories. Settings use `healthbridge.cache.ttl.<region>` in seconds. A bounded local lock coalesces overlapping misses on the same node and TTL jitter distributes expiration. Separate application instances may reload the same missing key.

Catalog writes bump a small PostgreSQL generation row transactionally. A read that starts after commit addresses the new generation, even if Redis was down during the write. Old keys expire without a blocking scan. Overlapping reads can finish with their earlier snapshot. A cache hit still reads the generation from PostgreSQL, so cache availability does not eliminate database dependency.

Rate limits use atomic, per-minute Redis counters with 65-second key TTLs. Endpoint and authenticated subject or socket IP are hashed. Forwarded headers are ignored. On Redis failure the ordinary public doctor list remains available. Login and expensive operations fall back to a PostgreSQL counter with half of the normal budget, rounded down with a minimum of one. A failure of both stores returns 503 for these routes. The fallback can grant a separate budget during a failover window. A two-second circuit delay avoids repeatedly waiting on Redis. Fixed windows allow bursts across adjacent periods.

See the [Spring Data Redis scripting reference](https://docs.spring.io/spring-data/redis/reference/redis/scripting.html).
