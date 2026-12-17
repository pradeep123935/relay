# Planned delivery flow

1. The booking app publishes a [booking event](../../contracts/examples/booking.json). Its key identifies the application. The caller supplies no destination.
2. Management resolves matching active subscriptions within that application. One transaction stores the event and one outbox entry per endpoint.
3. The publisher sends [delivery jobs](../../contracts/kafka/delivery-requested.json) to relay.delivery.requested. A stable delivery ID lets the Go consumer persist each job once before committing its offset.
4. A bounded worker pool claims due jobs under expiring leases. Workers sign the envelope, POST it to the validated destination and record each attempt. Keep signing secrets out of Kafka. Restrict the local mock exception to development.
5. Schedule timeouts, 429 and 5xx for retry with jitter. Move exhausted jobs to relay.delivery.dlq. Accept explicit replay requests via relay.delivery.replay.

Delivery is at least once. Receivers should deduplicate by event ID within each subscription.
