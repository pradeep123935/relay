#!/bin/sh
set -eu

# A published container port can reset connections while the process starts.
for port in 8080 8081 8082; do
  attempts=0
  until curl -fsS --connect-timeout 2 --max-time 3 "http://127.0.0.1:$port/health" >/dev/null 2>&1; do
    attempts=$((attempts + 1))
    if [ "$attempts" -ge 45 ]; then
      echo "Health check timed out on port $port" >&2
      exit 1
    fi
    sleep 2
  done
  echo "Port $port ready"
done
sh scripts/demo.sh
