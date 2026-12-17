# Planned PostgreSQL ownership

Management owns applications, API keys, event types, endpoints, subscriptions, events and outbox rows. Scope idempotency keys to each application. Enforce same-application references between event types and endpoints.

Delivery owns deliveries and attempt history. Each event and endpoint pair has a stable delivery ID. Management reads delivery history and requests replays through Kafka.
