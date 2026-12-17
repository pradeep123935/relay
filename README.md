# Relay

Relay is a webhook delivery project in Java and Go. The first milestone is a flight booking event delivered independently to email and SMS subscribers.

**Current status** — Service scaffolding. Both services expose health checks. The mock receiver simulates HTTP failures. Kafka and PostgreSQL are available in Compose. Event ingestion, persistence, topic consumption, HTTP dispatch and replay are still planned.

## Quick start

With Docker Desktop running, open a terminal in the repository root.

```sh
docker compose up --build -d
docker compose ps
```

Open [management](http://localhost:8080/health), [delivery](http://localhost:8081/health) or [receiver](http://localhost:8082/health). Health checks report process liveness only.

To try just the receiver, run `docker compose up --build -d mock-receiver`. In Git Bash or another POSIX shell run `sh scripts/demo.sh`. This sends three requests directly to the mock with one Webhook-Id. Expect HTTP 500, 500 and 200. The script acts as the sender.

Run `sh scripts/seed.sh` once Kafka is ready to create the three development topics. Stop the stack with `docker compose down`. The PostgreSQL volume survives shutdown.

## Development

| Path | Purpose |
| --- | --- |
| [Management](services/management-service) | Spring Boot 4, Java 21, Maven |
| [Delivery](services/delivery-service) | Go worker entry point, retry policy and HMAC helper |
| [Mock receiver](tools/mock-receiver) | Controllable HTTP responses on port 8082 |
| [Contracts](contracts) | OpenAPI and sample booking and delivery messages |
| [Architecture](docs/architecture) | Planned event routing and failure handling |
| [Database](docs/database) | Proposed data ownership |
| [Tests](tests) | Smoke checks and reserved test suites |

Run `make test` with Maven, Java 21 and Go 1.23+ installed. For optional monitoring use `docker compose -f docker-compose.yml -f docker-compose.monitoring.yml up -d`. Prometheus currently monitors itself. Application instrumentation and Grafana dashboards are pending.

Local development only. The example database password and plaintext Kafka listener are for local testing. Keep secrets out of source control.
