# TracePilot integration

This branch adds service instrumentation, structured logs and a Compose overlay. It can run independently. The [central guide and MCP server](https://github.com/pradeep123935/runweave/tree/tracepilot/observability/tracepilot) cover the three applications together.

From the root of this checkout with Docker Compose v2 and Python 3.12, run the following commands.

```powershell
python tracepilot/stack.py standalone up
python tracepilot/smoke.py
```

The probe creates synthetic local records, checks the submitted trace ID in Jaeger, finds the correlation ID in Loki and verifies Prometheus targets and Kafka consumer lag samples. Use only with disposable demo data. To stop, run `python tracepilot/stack.py standalone down`. Database volumes are retained.

For shared monitoring, start the shared stack once from RunWeave. Use `python tracepilot/stack.py connected up` here and pass `shared` to smoke.py. Run only one mode per project at a time. The application and telemetry endpoints require a trusted development network.
