# Running the monitored stack

From the repository root in PowerShell, with Docker Desktop running:

```powershell
$env:COMPOSE_FILE = 'docker-compose.yml;docker-compose.monitoring.yml'
docker compose up -d --build
docker compose ps
```

On Linux use `export COMPOSE_FILE=docker-compose.yml:docker-compose.monitoring.yml`. Use the same environment for shutdown with `docker compose down`. The monitoring overlay recreates services with OTLP enabled.

| Local tool | What to inspect |
| --- | --- |
| [Grafana overview](http://localhost:3000/d/relay-overview) | Sign in as admin with GRAFANA_PASSWORD (local default relay-local). Eight panels cover events, backlog, circuits, replays, status, throughput, mean attempt time and target health. |
| [Prometheus targets](http://localhost:9090/targets) | Management and delivery should both show UP. Scrapes occur every five seconds. |
| [Jaeger](http://localhost:16686) | Search relay-management or paste the X-Trace-Id returned by POST /events. Allow several seconds for batch export. |

Run the [booking example](../README.md). For a new event with a matching endpoint, expect event.accept, relay.delivery.requested publish, relay.delivery.requested consume and one webhook.post per attempt. The stack sends OTLP/HTTP directly to Jaeger. Tracing ends at the outbound client. Only the development overlay exports spans. Traces are in memory and metrics are local. Use synthetic data and keep ports private.

## Investigate a stalled delivery

- A growing relay_outbox_pending suggests Kafka is unavailable or acknowledgments are slow. Check management and Kafka logs. Publication retries after a 30-second claim expires.
- QUEUED with an empty outbox suggests consumer lag or a lost Kafka record. Verify broker and consumer group before changing data.
- READY or RETRY can wait for endpoint capacity, backoff or cooldown. relay_circuits_open includes endpoints awaiting a probe. An idle circuit waits for a new eligible job.
- RUNNING after a worker crash should recover when the lease expires. A repeated POST is possible. Use the event ID for receiver deduplication.
- FAILED requires intervention. Correct the receiver first and [replay](../services/management-service/README.md). An endpoint with a changed URL cannot receive an old payload through replay.

Metrics are aggregate snapshots. The management collector counts database rows and is intended for local-scale use. Worker counters include locally rejected attempts. Use database history for durable per-job evidence.

## Failure drill

Use a disposable, isolated Linux Compose project with the monitoring overlay. Set ENDPOINT_RPS=2 before startup. Run `sh tests/e2e/smoke.sh`, then `node tests/failure-scenarios/recovery.mjs`. This script kills the delivery container, stops Kafka, restarts both and writes test data. Do not run it on a shared stack. The Relay recovery CI workflow provisions its own runner for this purpose.
