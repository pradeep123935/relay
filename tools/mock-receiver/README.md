# Mock receiver

Run `go run .` and POST to port 8082. Use `/success`, `/failure`, `/timeout` (30 seconds), `/rate-limit`, `/unauthorized`, `/random` or `/flaky`. The last route cycles through 500, 500 and 200 per Webhook-Id. State resets when the process restarts.

For failure tests, /once returns 401 then 200, /recover returns three 503s then 200 per event ID, and /slow delays three seconds. /bench delays 20 ms before returning 200.
