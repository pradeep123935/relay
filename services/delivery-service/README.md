# Go delivery worker

Go 1.25+. Run `go test -race ./...`. The Compose service sets PGHOST, PGUSER, PGDATABASE, PGPASSWORD and KAFKA_BROKER. Start through Compose after migrations. GET /health on 8081 reports process liveness.

## Delivery contract

Each POST carries a JSON object with id, type and data. The UTF-8 signing key is the literal signingSecret returned at endpoint creation. Verify before parsing the body.

1. Read Webhook-Id and Webhook-Timestamp (Unix seconds). Reject stale timestamps.
2. Join the ID, timestamp and exact request body bytes with single ASCII periods.
3. Compute HMAC-SHA256 using the signing key. Compare Webhook-Signature with v1= followed by the lowercase hex digest using a constant-time comparison.
4. Deduplicate repeated event IDs and return 2xx for accepted deliveries.

Four workers claim durable jobs. HTTP timeout is five seconds. Network errors, 429 and 5xx receive up to three retries with 1, 2 and 4 second base delays plus 0–1 second jitter. Integer Retry-After values may extend the delay up to 300 seconds. Other non-2xx responses fail immediately. Redirects are never followed.

Only Compose's mock is enabled by default. WEBHOOK_HOSTS accepts comma-separated exact trusted HTTPS hostnames on port 443. Disallowed destinations fail without an HTTP response. Do not expose open registration or use this local stack on a public network.
