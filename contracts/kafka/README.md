# Kafka records

Both relay.delivery.requested and relay.delivery.dlq use a delivery UUID as the key and value, encoded as plain UTF-8 without quotes or a newline. The consumer resolves payload and endpoint details in PostgreSQL. The example JSON file describes the record for inspection. It is not the wire serialization.
