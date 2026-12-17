#!/bin/sh
set -eu
id="demo-$$"
for expected in 500 500 200; do
  actual=$(curl -sS -o /dev/null -w '%{http_code}' -H "Webhook-Id: $id" -H 'Content-Type: application/json' --data-binary @contracts/examples/booking.json http://localhost:8082/flaky)
  echo "Expected $expected, got $actual"
  test "$expected" = "$actual"
done
