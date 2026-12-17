# Relay

Relay delivers signed HTTP webhooks from a Spring Boot API through a PostgreSQL outbox, Kafka and four Go workers per process. One event creates a separate job for each matching endpoint. A failed receiver retries independently.

```mermaid
flowchart TD
    A[Booking application] --> B[Spring Boot API]
    B --> C[(PostgreSQL events and jobs)]
    C --> D[Outbox publisher]
    D --> E[Kafka delivery IDs]
    E --> F[Go consumer]
    F --> G[Leased jobs]
    G --> H[HTTP workers]
    H --> I[Webhook receivers]
    H --> J[(Attempt history)]
```

## Start locally

With Docker Desktop running, open PowerShell at the repository root.

```powershell
docker compose up -d --build
docker compose ps
Invoke-RestMethod http://localhost:8080/health
```

Compose starts Kafka and PostgreSQL automatically. Flyway applies migrations on startup. If the API is still starting, check `docker compose logs management` and retry the health check.

### Register a flight booking webhook

```powershell
$api = 'http://localhost:8080/api/v1'
$app = Invoke-RestMethod -Method Post -Uri "$api/applications" -ContentType application/json -Body '{"name":"Flight Booking"}'
$headers = @{ Authorization = "Bearer $($app.apiKey)" }

foreach ($type in 'booking.confirmed','booking.cancelled') {
    $body = @{ name = $type } | ConvertTo-Json
    Invoke-RestMethod -Method Post -Uri "$api/event-types" -Headers $headers -ContentType application/json -Body $body
}

$body = @{
    url = 'http://mock-receiver:8082/flaky'
    eventTypes = @('booking.confirmed','booking.cancelled')
} | ConvertTo-Json
$endpoint = Invoke-RestMethod -Method Post -Uri "$api/endpoints" -Headers $headers -ContentType application/json -Body $body
Invoke-RestMethod -Uri "$api/endpoints" -Headers $headers
```

Expect one enabled endpoint with two event types. The creation response is the only place to retrieve the raw key. Keep it out of source control and logs. The local mock hostname resolves inside Compose.

The endpoint creation response also includes a one-time `signingSecret`. Store it at the receiver. The [worker guide](services/delivery-service/README.md) explains verification.

### Publish and inspect a booking

Run this before disabling the endpoint. Reusing the same key with the same JSON returns the original receipt. A different payload with that key returns 409.

```powershell
$publish = $headers.Clone()
$publish['Idempotency-Key'] = 'booking-123-confirmed'
$event = Get-Content -Raw contracts/examples/booking.json
$receipt = Invoke-RestMethod -Method Post -Uri "$api/events" -Headers $publish -ContentType application/json -Body $event
$receipt
for ($i = 0; $i -lt 60; $i++) {
    $jobs = Invoke-RestMethod -Uri "$api/deliveries?eventId=$($receipt.eventId)" -Headers $headers
    if ($jobs[0].status -in 'DELIVERED','FAILED','CANCELLED') { break }
    Start-Sleep -Seconds 2
}
$jobs
Invoke-RestMethod -Uri "$api/deliveries/$($jobs[0].id)/attempts" -Headers $headers
```

The mock `/flaky` endpoint returns 500 twice, then 200. Expect one DELIVERED job with three recorded attempts. A 202 receipt means PostgreSQL accepted the event. Check delivery history for the HTTP outcome.

### Replace subscriptions and disable the endpoint

```powershell
$url = "$api/endpoints/$($endpoint.id)"
Invoke-RestMethod -Method Patch -Uri $url -Headers $headers -ContentType application/json -Body '{"eventTypes":["booking.confirmed"]}'
Invoke-RestMethod -Method Delete -Uri $url -Headers $headers
Invoke-RestMethod -Uri "$api/endpoints" -Headers $headers
```

The endpoint remains visible with `enabled=false`. PATCH with `{"enabled":true}` to resume matching. See the [API reference](services/management-service/README.md) and [OpenAPI contract](contracts/openapi/relay.yml).

## Test and operate

- Run `node tests/e2e/delivery.mjs` against the full stack to test concurrent duplicate submissions, routing to three endpoints, retries, permanent failure and tenant isolation.
- With management running in Compose, run `node tests/e2e/registration.mjs` using Node 20+. This creates two test applications and checks key isolation, rollback and disabling.
- Run `docker compose up -d --build` for the full development stack. Run `sh tests/e2e/smoke.sh` in Git Bash to check all three processes and send three direct mock requests. Expected HTTP statuses are 500, 500 and 200.
- Run `sh scripts/seed.sh` after Kafka starts to create development topics. Use `docker compose -f docker-compose.yml -f docker-compose.monitoring.yml up -d` for optional monitoring. Prometheus currently scrapes itself.
- Run `make test` with Java 21, Maven and Go 1.25+. Set [RELAY_TEST_URL](services/management-service/README.md) for database tests.
- Stop with `docker compose down`. PostgreSQL retains data in a named volume.

## Project guide

[Architecture](docs/architecture) · [Database](docs/database) · [Go worker](services/delivery-service) · [Mock receiver](tools/mock-receiver) · [Example messages](contracts/examples)

Local development only. By default only the bundled mock receives POSTs. Explicitly list trusted HTTPS hosts in WEBHOOK_HOSTS for external tests. Signing secrets are stored in PostgreSQL as plaintext. Registration is open, ports are loopback-bound and the default database password is for local testing. Restrict registration and configure credentials before deployment.
