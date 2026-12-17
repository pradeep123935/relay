# PostgreSQL ownership

Flyway creates the management schema. [V1](../../services/management-service/src/main/resources/db/migration/V1__applications.sql) creates applications and API keys. Only SHA-256 digests of random keys are stored. Revoked keys cannot authenticate. [V2](../../services/management-service/src/main/resources/db/migration/V2__endpoints.sql) adds routing configuration.

```mermaid
erDiagram
  APPLICATIONS ||--o{ API_KEYS : authenticates
  APPLICATIONS ||--o{ EVENT_TYPES : defines
  APPLICATIONS ||--o{ ENDPOINTS : owns
  EVENT_TYPES ||--o{ SUBSCRIPTIONS : selects
  ENDPOINTS ||--o{ SUBSCRIPTIONS : receives
```

Both subscription foreign keys include application_id. This makes cross-application subscriptions invalid even if two applications define the same name. The routing index starts with application_id and event_type.

Creating or updating an endpoint and replacing subscriptions share a transaction. The endpoint update locks the row. A missing event type rolls back even a partial replacement. Disabling preserves the subscriptions and excludes the endpoint from matching.

[V3](../../services/management-service/src/main/resources/db/migration/V3__events_and_delivery.sql) provisions event storage and delivery state. The local services share a database role.

| Table | Guarantee |
| --- | --- |
| management.events | One request key per application. Equality compares event type and JSONB data. |
| delivery.jobs | One job per event and endpoint, with an immutable URL snapshot. |
| delivery.attempts | One row per recorded attempt number. Null HTTP status indicates no response. |
| management.outbox | Delivery and dead-letter notifications are retried until Kafka acknowledges them. |

The endpoint signing secret is readable by the worker. Protect database access and encrypt secrets before deployment. Attempts and published rows have no automatic retention policy yet.

## V4 recovery and tracing

[Migration](../../services/management-service/src/main/resources/db/migration/V4__recovery_and_tracing.sql) adds a per-endpoint admission window and breaker, plus trace context on outbox rows and jobs. A probe references the current lease token. Stale responses cannot close an open circuit.

A replay transaction locks the job, records a key unique to that delivery, advances cycle_start to the current attempt count, requeues the job and appends an outbox record. Attempt numbers remain monotonic. The current retry budget is based on attempts minus cycle_start.
