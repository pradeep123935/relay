# Management API

Java 21, Spring Boot, JDBC and PostgreSQL. Start with the [PowerShell walkthrough](../../README.md) or import the [OpenAPI contract](../../contracts/openapi/relay.yml).

## HTTP routes

Use the prefix `/api/v1` and JSON bodies. Registration is open for local development. All other routes below require `Authorization: Bearer <apiKey>`. The key selects the application. GET /health is public and outside the prefix.

| Method | Route | Success | Behaviour |
| --- | --- | --- | --- |
| POST | /applications | 201 | Supply name (1–100 characters). Returns id, name and apiKey once. |
| GET | /applications | 200 | Returns only the caller's application without its key. |
| POST | /event-types | 201 | Supply name, e.g. booking.confirmed. Use lowercase dotted segments starting with a letter, at most 100 characters total. |
| GET | /event-types | 200 | Lists registered names in alphabetical order. |
| POST | /endpoints | 201 | Supply url and eventTypes. Requires 1–100 distinct registered names. |
| GET | /endpoints | 200 | Includes disabled endpoints and their subscriptions. |
| PATCH | /endpoints/{id} | 200 | Supply url, enabled or eventTypes. A provided list replaces all subscriptions atomically. |
| DELETE | /endpoints/{id} | 204 | Disables the endpoint. Its URL stays reserved. |

Endpoint URLs must use HTTPS without credentials or fragments. Only with ALLOW_MOCK=true is http://mock-receiver:8082 allowed. URL syntax checks occur during registration. A future sender must separately enforce network destination and redirect restrictions.

Invalid input or unknown event types return 400. Missing or invalid keys return 401. An unknown or foreign endpoint returns 404. Duplicate URLs and event names within one application return 409.

## Events and history

| Method | Route | Success | Behaviour |
| --- | --- | --- | --- |
| POST | /events | 202 | Supply Idempotency-Key (1–128 visible ASCII characters), registered type and JSON object data up to 256 KiB after serialization. |
| GET | /events/{id} | 200 | Returns eventId, type and deliveryCount. |
| GET | /deliveries?eventId={id} | 200 | Lists up to 500 jobs, newest events first. Omit the filter for all application events. |
| GET | /deliveries/{id}/attempts | 200 | Returns chronological outcomes and HTTP statuses. |

The same key with different content returns 409. Unknown event types return 400. Endpoint creation returns signingSecret once. The API stores events even when Kafka is offline. Outbox publication is enabled in Compose. For standalone Java set KAFKA_ENABLED=true and KAFKA_BROKER=localhost:9092 with Kafka running.

## Manual replay

POST `/api/v1/deliveries/{id}/replay` with a bearer key and a fresh Idempotency-Key. Send no body. A 202 has no response body. A repeated key for that delivery returns 202 even after success. A different key requires FAILED status, an enabled endpoint and an unchanged URL. Conflicts return 409. Foreign delivery IDs return 404.

Replay preserves the event ID, delivery ID, previous attempts and dead-letter record. The new cycle permits up to four more attempts. The receiver must still deduplicate completed side effects. Replay respects endpoint limits and an open breaker.

POST /events and replay expose X-Trace-Id. Only the request that creates an outbox row has downstream spans. GET /metrics is unauthenticated for local Prometheus. Restrict access before deployment.

## Local development

Run `docker compose up -d postgres` at the repository root. From this directory run `mvn spring-boot:run`. JDBC_URL defaults to jdbc:postgresql://localhost:5432/relay, user relay. Set POSTGRES_PASSWORD to match Compose if changed. Run `mvn test` for validation tests.

For the PostgreSQL suite set `$env:RELAY_TEST_URL = 'jdbc:postgresql://localhost:5432/relay_test'` in PowerShell before running Maven. Use a separate existing database writable by relay. The tests apply migrations and create test data. Java CI provisions this database automatically.
