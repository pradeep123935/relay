# Registration and routing

```mermaid
sequenceDiagram
    participant F as Flight Booking
    participant M as Management API
    participant P as PostgreSQL
    F->>M: Register application
    M->>P: Save application and key digest
    M-->>F: Return key once
    F->>M: Define booking.confirmed
    M->>P: Save scoped event type
    F->>M: Register email URL and subscriptions
    M->>P: Commit endpoint and subscriptions together
    M-->>F: Return enabled endpoint
```

The key determines the application for each authenticated request. The matching query selects enabled endpoints for one application and event type. Delivery uses the following lifecycle.

```mermaid
flowchart TD
    A[QUEUED] -->|Kafka record persisted| B[READY]
    B --> C[RUNNING]
    C -->|2xx| D[DELIVERED]
    C -->|Temporary failure| E[RETRY]
    E -->|Due| C
    C -->|Expired lease| C
    C -->|URL changed or disabled| F[CANCELLED]
    C -->|Permanent or exhausted| G[FAILED]
    G --> H[DLQ outbox]
    G -->|Manual replay| A
```

1. POST /api/v1/events authenticates the application and validates the event type. One transaction writes the event, one job per enabled subscriber and one outbox row per job. No subscribers means zero jobs. Repeating the key never reroutes the original event.
2. Every 60 ms after the previous batch completes, Spring Boot claims up to 50 rows with SKIP LOCKED. It pipelines sends and batches acknowledged database updates. It publishes the job UUID as Kafka key and value, then marks the row published after acknowledgment. Unconfirmed claims become eligible again after 30 seconds.
3. The Go consumer commits offsets after changing QUEUED jobs to READY. Duplicate records cannot reset jobs. Workers claim due jobs under 30-second leases. They read the database payload and endpoint secret, check the destination, then release database locks before the HTTP call.
4. Each result transaction checks the lease token, updates status and writes history. Permanent failures and exhausted retries enqueue a UUID for relay.delivery.dlq. A disabled endpoint or changed URL cancels a pending attempt. Subscription edits affect future events.
5. Delivery is at least once. If the receiver succeeds but the worker exits before recording it, another worker may send it again. Deduplicate by Webhook-Id per receiver.

Kafka and PostgreSQL share durable local volumes. A lost broker log after acknowledgment can strand a QUEUED job. Broker replication, reconciliation after log loss, and secret rotation are future work.

## Reliability and diagnostics

Workers share [endpoint limits and circuit state](../../services/delivery-service/README.md) through PostgreSQL. Each retry or replay still checks endpoint eligibility. The outbox carries W3C trace context into the Kafka record headers. The consumer persists its child context with READY, so retries and lease recovery can continue the trace. Receiver payloads never contain tracing secrets. See the [operations guide](../operations.md).
