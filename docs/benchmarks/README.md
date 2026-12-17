# Webhook delivery benchmark

**Keep four workers as the local default.** On the two comparison runs they completed 79.9 and 101.3 deliveries per second. Eight workers did not beat four in either run. This is a short, single-machine experiment with one synthetic receiver.

## Observations

Each row represents 240 accepted events and 240 completed deliveries. Latencies are milliseconds. The two rates have different measurement windows.

| Trial | Workers | Accepted/s | API p95 | API p99 | Delivered/s | Delivery p95 | Delivery p99 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Baseline | 4 | 221.9 | 61.0 | 114.3 | 49.8 | 3432 | 3771 |
| A | 4 | 235.2 | 63.5 | 81.4 | 79.9 | 1996 | 2013 |
| A | 1 | 308.0 | 45.9 | 56.9 | 36.2 | 5625 | 5830 |
| A | 8 | 219.9 | 65.3 | 89.9 | 57.6 | 3268 | 3278 |
| B | 4 | 273.1 | 49.8 | 105.2 | 101.3 | 1473 | 1501 |
| B | 1 | 405.2 | 32.3 | 40.2 | 38.0 | 5508 | 5697 |
| B | 8 | 224.9 | 80.1 | 93.7 | 98.6 | 1551 | 1558 |

[Raw results](results.json) · [Baseline job](https://github.com/pradeep123935/relay/actions/runs/50107948515/job/154496931541) · [Trial A](https://github.com/pradeep123935/relay/actions/runs/50108721712/job/154499612041) · [Trial B](https://github.com/pradeep123935/relay/actions/runs/50109074586/job/154500858903)

The baseline waited for a Kafka acknowledgment and database update per record. It also allowed 300 ms of idle delay in each of the publisher and worker loops. The revised publisher pipelines up to 50 sends, batches updates for acknowledged rows and uses 60 ms delays in both loops. This trades additional polling for shorter delays. Endpoint controls were added at the same time. Runner variation and multiple changes prevent attribution to a single optimization.

A single worker must wait for the receiver's 20 ms response delay plus database and network overhead. The simulated delay alone limits one serial worker to roughly 50 deliveries per second. The high single-worker API acceptance rate hides a queue that takes over five seconds to drain for the slowest 5% of events. Higher concurrency competes for the same endpoint row, database connections and runner CPU. Confirm the dominant bottleneck with profiling before raising concurrency.

## Reproduce

Use a dedicated Linux Docker host with Compose, Node 20+ and a POSIX shell. The scripts restart the Go worker. They assume standard local ports, the development database credentials, the default rate limit of 200 per endpoint per second, and monitoring disabled.

```sh
docker compose up -d --build
sh tests/e2e/smoke.sh
node tests/e2e/registration.mjs
node tests/e2e/delivery.mjs
sh tests/performance/compare.sh
docker compose down
```

The comparison script selects four, one and eight workers in sequence, then restores the configured count. Each trial registers a new application and one /bench endpoint. k6 1.0.0 uses eight virtual users, shared iterations, unique keys and one JSON event per request. The mock sleeps 20 ms before responding with HTTP 200. Look for K6_RESULT and DB_RESULT in stdout. Run the baseline on commit 4771840 using `node tests/performance/run.mjs 4` in place of compare.sh.

- **API** uses k6 HTTP request duration through the 202 response. Accepted/s is the k6 request rate during the burst.
- **Delivery** measures PostgreSQL event transaction start through the recorded successful attempt transaction timestamp. Delivered/s divides 240 by the interval from the earliest event to the final completion. Queueing and receiver time are included.
- **Environment** uses GitHub-hosted ubuntu-latest runners with PostgreSQL 17, Kafka 3.9.1, one Spring Boot container and one Go process. CPU model and memory were not recorded. Metrics exclude external Internet traffic and production TLS handshakes.

These runs do not establish sustained capacity or service-level objectives. The baseline has one sample and the comparison has two. Repeat longer trials with randomized order and more destinations before making a production sizing decision.
