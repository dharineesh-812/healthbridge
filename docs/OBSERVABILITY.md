
# Operational visibility

The administrator System Operations area displays runtime health, Redis cache outcomes, outbox status and age, RabbitMQ queue depths, research and simulated preauthorization status, and failed-event replay. It polls every 15 seconds and handles partial availability. Safe operational metadata is paginated, and event payloads and service credentials are absent.

Actuator publishes minimal health and probe status. Readiness checks PostgreSQL along with the Spring readiness state. Redis, RabbitMQ and MinIO are monitored independently in the authenticated operations API so their outages can report degradation while applicable routes continue. The Prometheus scrape uses administrator authentication. Micrometer exposes standard HTTP and Hikari measurements and bounded labels for cache outcomes, rate limits, publication attempts, processing durations and research generation.

Use `HEALTHBRIDGE_LOG_FORMAT=ecs` for structured JSON console output. The application validates a supplied UUID correlation ID or generates one, propagates it into the outbox, and restores it for consumers. A causation field links nested event creation to the originating delivery. MDC scopes are closed after use. Operational failures use fixed error categories. Public health responses abbreviate component data and financial, healthcare and research contents stay out of operations responses.

Run `node e2e/operations.mjs` from `frontend` for the dashboard smoke check. On the isolated development stack, `HEALTHBRIDGE_SIMULATE_STAGE7_OUTAGES=1` exercises Redis fallback and broker recovery. The same flag with `node e2e/appointments.mjs` verifies a booking and both notification events across a RabbitMQ outage. `HEALTHBRIDGE_SIMULATE_STAGE7_RESTART=1` with the operations script restarts the local Compose-backed application using the development launchers and checks publication of the same pending event.
