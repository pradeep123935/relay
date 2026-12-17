# Relay

Relay manages outbound webhook subscriptions. A flight booking application can define `booking.confirmed` and register separate email and SMS endpoints for that event.

**Implemented** — Spring Boot registration, one-time API key issuance, event types, endpoint management and subscription matching in PostgreSQL. The Go mock receiver simulates downstream failures.

**Planned** — Publishing an event, sending it through Kafka and delivering it to subscribers. The Go worker currently exposes health checks and includes retry classification and signing helpers. Registering an endpoint sends no traffic.

## Start locally

With Docker Desktop running, open PowerShell at the repository root.

```powershell
docker compose up -d --build management mock-receiver
docker compose ps
Invoke-RestMethod http://localhost:8080/health
```

Compose starts PostgreSQL automatically. Flyway applies migrations on startup. If the API is still starting, check `docker compose logs management` and retry the health check.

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

### Replace subscriptions and disable the endpoint

```powershell
$url = "$api/endpoints/$($endpoint.id)"
Invoke-RestMethod -Method Patch -Uri $url -Headers $headers -ContentType application/json -Body '{"eventTypes":["booking.confirmed"]}'
Invoke-RestMethod -Method Delete -Uri $url -Headers $headers
Invoke-RestMethod -Uri "$api/endpoints" -Headers $headers
```

The endpoint remains visible with `enabled=false`. PATCH with `{"enabled":true}` to resume matching. See the [API reference](services/management-service/README.md) and [OpenAPI contract](contracts/openapi/relay.yml).

## Test and operate

- With management running in Compose, run `node tests/e2e/registration.mjs` using Node 20+. This creates two test applications and checks key isolation, rollback and disabling.
- Run `docker compose up -d --build` for the full development stack. Run `sh tests/e2e/smoke.sh` in Git Bash to check all three processes and send three direct mock requests. Expected HTTP statuses are 500, 500 and 200.
- Run `sh scripts/seed.sh` after Kafka starts to create development topics. Use `docker compose -f docker-compose.yml -f docker-compose.monitoring.yml up -d` for optional monitoring. Prometheus currently scrapes itself.
- Run `make test` with Java 21, Maven and Go 1.23+. Set [RELAY_TEST_URL](services/management-service/README.md) for database tests.
- Stop with `docker compose down`. PostgreSQL retains data in a named volume.

## Project guide

[Architecture](docs/architecture) · [Database](docs/database) · [Go worker](services/delivery-service) · [Mock receiver](tools/mock-receiver) · [Example messages](contracts/examples)

Local development only. Registration is open, ports are loopback-bound and the default database password is for local testing. Restrict registration and configure credentials before deployment.
