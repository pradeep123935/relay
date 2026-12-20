import json
import time
import urllib.request as http
from urllib.parse import urlencode
from uuid import uuid4
from stack import PROJECT, endpoints, write
import sys

ports = endpoints("shared" if "shared" in sys.argv else PROJECT)
def query(kind, path, **params):
    with http.urlopen(f"http://127.0.0.1:{ports[kind]}{path}?"+urlencode(params), timeout=5) as response:
        return json.load(response)

def until(fn):
    last = None
    for _ in range(60):
        try:
            if value := fn():
                return value
        except Exception as ex:
            last = str(ex)
        time.sleep(2)
    raise AssertionError(f"Missing telemetry: {last}")

def send(url, body=None, headers=None):
    request=http.Request(url,data=json.dumps(body).encode() if body else None,
        headers={"Content-Type":"application/json",**(headers or {})})
    with http.urlopen(request,timeout=8) as response:
        return json.load(response)

until(lambda: query("prometheus","/api/v1/query",query='up{project="'+PROJECT+'"} == 1')["data"]["result"])
trace=uuid4().hex
headers={"traceparent":"00-"+trace+"-1234567890abcdef-01","X-Correlation-ID":"test-"+trace,"Idempotency-Key":trace}
if PROJECT=="relay":
    base="http://127.0.0.1:8080/api/v1/"
    app=send(base+"applications",{"name":"Probe-"+trace})
    headers["Authorization"]="Bearer "+app["apiKey"]
    send(base+"event-types",{"name":"probe.created"},headers)
    send(base+"endpoints",{"url":"http://mock-receiver:8082/success","eventTypes":["probe.created"]},headers)
    send(base+"events",{"type":"probe.created","data":{"probe":True}},headers)
elif PROJECT=="ledgerflow":
    headers["Authorization"]="Bearer demo-operator"
    buyer=send("http://127.0.0.1:8090/api/v1/customers",{"name":"Probe"},headers)
    send("http://127.0.0.1:8090/api/v1/accounts",{"customerId":buyer["id"],"kind":"WALLET"},
         {**headers,"Idempotency-Key":uuid4().hex})
else:
    send("http://127.0.0.1:8100/v1/runs",{"orderId":"Probe","quantity":1,"unitPricePaise":1,
        "steps":["QUOTE"],"maxAttempts":2,"delaySeconds":0},headers)
write("trace",trace)
print("PASS request",PROJECT,trace,flush=True)
until(lambda: query("jaeger","/api/traces/"+trace)["data"][0]["spans"])
print("PASS trace",trace,flush=True)
until(lambda: query("loki","/loki/api/v1/query_range",query='{project="'+PROJECT+'"} |= "test-'+trace+'"',
    start=str(time.time_ns()-600_000_000_000),end=str(time.time_ns()))["data"]["result"])
print("PASS correlated logs",flush=True)
targets=until(lambda: (r if (r:=query("prometheus","/api/v1/query",query='up{project="'+PROJECT+'"} == 1')["data"]["result"])
    and len(r)==(1 if PROJECT=="runweave" else 3) else None))
print("PASS metrics",[x["metric"]["component"] for x in targets])

if PROJECT!="runweave":
    rows=until(lambda: query("prometheus","/api/v1/query",
        query='kafka_consumergroup_lag{project="'+PROJECT+'",component="lag"}')["data"]["result"])
    assert all("consumergroup" in x["metric"] and "topic" in x["metric"] for x in rows)
    print("PASS Kafka partition samples",len(rows))
