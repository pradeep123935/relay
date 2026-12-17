#!/bin/sh
set -eu
for topic in requested replay dlq; do
  docker compose exec -T kafka /opt/kafka/bin/kafka-topics.sh --bootstrap-server kafka:29092 --create --if-not-exists --topic "relay.delivery.$topic" --partitions 3 --replication-factor 1
done
