# Go delivery worker

Go 1.25+. Run `go test -race ./...`. The Compose service sets PGHOST, PGUSER, PGDATABASE, PGPASSWORD and KAFKA_BROKER. Start through Compose after migrations. GET /health on 8081 reports process liveness.

## Delivery contract

Each POST carries a JSON object with id, type and data. The UTF-8 signing key is the literal signingSecret returned at endpoint creation. Verify before parsing the body.

1. Read Webhook-Id and Webhook-Timestamp (Unix seconds). Reject stale timestamps.
2. Join the ID, timestamp and exact request body bytes with single ASCII periods.
3. Compute HMAC-SHA256 using the signing key. Compare Webhook-Signature with v1= followed by the lowercase hex digest using a constant-time comparison.
4. Deduplicate repeated event IDs and return 2xx for accepted deliveries.

WORKERS sets 1–32 concurrent loops per process (default 4). They claim durable jobs. HTTP timeout is five seconds. Each replay starts a new retry budget. Network errors, 429 and 5xx receive up to three retries with 1, 2 and 4 second base delays plus 0–1 second jitter. Integer Retry-After values may extend the delay up to 300 seconds. Other non-2xx responses fail immediately. Redirects are never followed.

Only Compose's mock is enabled by default. WEBHOOK_HOSTS accepts comma-separated exact trusted HTTPS hostnames on port 443. Disallowed destinations fail without an HTTP response. Do not expose open registration or use this local stack on a public network.

## Endpoint controls

ENDPOINT_RPS defaults to 200. It limits admissions per endpoint UUID in each UTC wall-clock second across replicas. Windows may burst across a second boundary. All replicas must use the same setting. Retries and replays count against the limit. The database locks both the job and endpoint while reserving the slot, and releases them before HTTP.

Three consecutive transient outcomes open the endpoint circuit for ten seconds. Already running POSTs can finish. After cooldown a single job probes the endpoint. A transient failure reopens it. A non-transient response clears the circuit, though a 4xx other than 429 still fails that job. A crashed probe expires with its 30-second lease.

The worker exposes /metrics on port 8081. Each process tracks attempts, successes, retries, failures and elapsed time. Counters reset on restart. No customer URLs, IDs, secrets or payloads are metric labels.
