"""Generate isolated or shared monitoring overlays with the Python standard library."""
import argparse
import json
from pathlib import Path
import subprocess

HERE = Path(__file__).resolve().parent
PROJECT = (HERE / "project").read_text().strip()
ROOT = HERE.parent
APPS = {
    "relay": {"management": (8080, "/metrics", "/health"), "delivery": (8081, "/metrics", "/health")},
    "ledgerflow": {"ledger": (8090, "/actuator/prometheus", "/actuator/health"),
                   "reconciliation": (8091, "/actuator/prometheus", "/actuator/health")},
    "runweave": {"coordinator": (8100, "/metrics", "/v1/scheduler")},
}
PORTS = {"relay": 0, "ledgerflow": 1, "runweave": 2, "shared": 3}
NETWORK = "tracepilot-observability"


def endpoints(scope):
    i = PORTS[scope]
    return {"prometheus": 9094 if scope=="runweave" else 9090+i, "loki": 3100+i, "jaeger": 16686+i, "forward": 24224+i}


def write(name, text):
    path = HERE / ".generated" / name
    path.parent.mkdir(exist_ok=True)
    path.write_text(text, encoding="utf-8")
    return path.as_posix()


def stack(scope):
    ports = endpoints(scope)
    projects = list(APPS) if scope == "shared" else [scope]
    scrapes = []
    for project in projects:
        targets = dict(APPS[project])
        if project != "runweave":
            targets["lag"] = (9308, "/metrics", "")
        for name, (port, path, _) in targets.items():
            scrapes.append({"job_name": project+"-"+name, "metrics_path": path,
                "static_configs": [{"targets": [f"{project}-{name}:{port}"],
                                    "labels": {"project": project, "component": name}}]})
    config = {"global": {"scrape_interval": "5s", "scrape_timeout": "4s"}, "scrape_configs": scrapes}
    metrics = write(scope+"-prometheus.yml", json.dumps(config, indent=2))
    # Each Docker log tag is a fixed service identifier. Preserve JSON as the log line.
    forward = """[SERVICE]
    Flush 1
    Log_Level warn
[INPUT]
    Name forward
    Listen 0.0.0.0
    Port 24224
    Mem_Buf_Limit 16M
"""
    for project in projects:
        for name in list(APPS[project]) + (["worker"] if project=="runweave" else []):
            forward += f"""[OUTPUT]
    Name loki
    Match {project}.{name}
    Host tp-{scope}-loki
    Port 3100
    Labels project={project},component={name}
    Remove_Keys container_id,container_name,source
    Drop_Single_Key raw
    Retry_Limit 5
"""
    logs = write(scope+"-fluent.conf", forward)
    result = {}
    for name, image, port, settings in [
        ("prometheus", "prom/prometheus:v3.3.1", 9090, {"volumes": [metrics+":/etc/prometheus/prometheus.yml:ro"]}),
        ("loki", "grafana/loki:3.4.2", 3100, {"command": ["-config.file=/etc/loki/local-config.yaml"]}),
        ("jaeger", "jaegertracing/all-in-one:1.64.0", 16686, {"environment": {"COLLECTOR_OTLP_ENABLED": "true"}}),
        ("forward", "fluent/fluent-bit:3.2.10", 24224, {"volumes": [logs+":/fluent-bit/etc/fluent-bit.conf:ro"]}),
    ]:
        result[f"tp-{scope}-{name}"] = {"image": image, "networks": ["telemetry"],
            "ports": [f"127.0.0.1:{ports[name]}:{port}"], **settings}
    return result


def overlay(mode):
    shared = mode in ("shared", "connected")
    scope = "shared" if shared else PROJECT
    services = {} if mode == "connected" else stack(scope)
    config = {"services": services, "networks": {"telemetry": {"external": True, "name": NETWORK}}}
    if mode == "shared":
        return config
    project = PROJECT
    if project != "runweave":
        services["lag"] = {"image": "danielqsj/kafka-exporter:v1.8.0",
            "command": ["--kafka.server=kafka:29092","--offset.show-all"],
            "depends_on": {"kafka":{"condition":"service_healthy"}}, "restart":"on-failure",
            "networks":{"default":{}, "telemetry":{"aliases":[project+"-lag"]}}}
    if project != "relay":
        config["volumes"]={"tp-agent":{}}
        services["tp-agent"]={"image":"maven:3.9-eclipse-temurin-21",
            "command":["mvn","-B","-ntp","org.apache.maven.plugins:maven-dependency-plugin:3.8.1:copy",
            "-Dartifact=io.opentelemetry.javaagent:opentelemetry-javaagent:2.17.0",
            "-DoutputDirectory=/agent","-Dmdep.stripVersion=true"],"volumes":["tp-agent:/agent"]}
    for name in list(APPS[project]) + (["worker"] if project=="runweave" else []):
        env = {"OTEL_EXPORTER_OTLP_ENDPOINT": f"http://tp-{scope}-jaeger:4318",
               "OTEL_EXPORTER_OTLP_INSECURE":"true","OTEL_SERVICE_NAME":project+"-"+name}
        item = {"environment":env,"networks":{"default":{},"telemetry":{"aliases":[project+"-"+name]}},
                "logging":{"driver":"fluentd","options":{"fluentd-address":f"127.0.0.1:{endpoints(scope)['forward']}",
                      "fluentd-async":"true","fluentd-buffer-limit":"2048","tag":project+"."+name}}}
        if name not in ("worker","delivery"):
            env["LOGGING_STRUCTURED_FORMAT_CONSOLE"]="logstash"
            if project!="relay":
                env.update(JAVA_TOOL_OPTIONS="-Xmx384m -javaagent:/agent/opentelemetry-javaagent.jar",
                            OTEL_EXPORTER_OTLP_PROTOCOL="http/protobuf", OTEL_METRICS_EXPORTER="none",
                            OTEL_LOGS_EXPORTER="none",OTEL_INSTRUMENTATION_LOGBACK_MDC_ENABLED="true")
                item.update(volumes=["tp-agent:/agent:ro"],depends_on={"tp-agent":{"condition":"service_completed_successfully"}})
        services[name]=item
    return config


def main():
    parser=argparse.ArgumentParser()
    parser.add_argument("mode",choices=["standalone","shared","connected"])
    parser.add_argument("action",choices=["up","down","config","ps","logs"])
    args=parser.parse_args()
    cmd=["docker","compose"]
    if args.mode=="shared":
        cmd+=["-p","tracepilot-shared"]
    else:
        cmd+=["-f",str(ROOT / ("docker-compose.yml" if PROJECT=="relay" else "compose.yaml"))]
    cmd+=["-f",write(args.mode+".json", json.dumps(overlay(args.mode),indent=2)),args.action]
    if args.action=="up":
        if subprocess.run(["docker","network","inspect",NETWORK],capture_output=True).returncode:
            subprocess.run(["docker","network","create",NETWORK],check=True)
        cmd+=["-d","--build","--wait","--wait-timeout","300"]
    if args.action=="config":
        cmd+=["--quiet"]
    if args.action=="logs":
        cmd+=["--tail=40"]
    subprocess.run(cmd,check=True,cwd=ROOT)


if __name__=="__main__":
    main()
