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

Future migrations will add events and the outbox. Delivery attempts and leases belong to the Go worker.
