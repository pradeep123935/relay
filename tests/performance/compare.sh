#!/bin/sh
set -eu
# Run only against an isolated development stack. Recreate the worker between trials.
for workers in 4 1 8; do
  WORKERS="$workers" docker compose up -d --no-deps delivery
  sh tests/e2e/smoke.sh
  # Wait for the Kafka consumer to join before measuring a new workload.
  sleep 6
  node tests/performance/run.mjs "$workers"
done
docker compose up -d --no-deps delivery
