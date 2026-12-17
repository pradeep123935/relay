#!/bin/sh
set -eu
for port in 8080 8081 8082; do
  curl --retry 15 --retry-delay 2 --retry-connrefused -fsS "http://localhost:$port/health"
done
sh scripts/demo.sh
