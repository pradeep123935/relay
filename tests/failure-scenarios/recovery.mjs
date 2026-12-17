import assert from 'node:assert/strict';

const base = 'http://127.0.0.1:8080/api/v1';
async function request(method, path, status, key, payload, token) {
  const headers = { 'Content-Type': 'application/json' };
  if (token) headers['Idempotency-Key'] = token;
  if (key) headers.Authorization = 'Bearer ' + key;
  const response = await fetch(base + path, { method, headers, body: JSON.stringify(payload) });
  if (path === "/events") lastTrace = response.headers.get("x-trace-id");
  assert.equal(response.status, status, method + ' ' + path + ' returned ' + response.status);
  if (status !== 204 && response.ok && !path.endsWith('/replay')) return response.json();
}

import {execFileSync} from 'node:child_process';
import {randomUUID} from 'node:crypto';

let lastTrace;
const compose=(...args)=>execFileSync('docker',['compose',...args],{encoding:'utf8'}).trim();
const sql=query=>compose('exec','-T','postgres','psql','-U','relay','-At','-v','ON_ERROR_STOP=1','-c',query);
const sleep=ms=>new Promise(resolve=>setTimeout(resolve,ms));

async function waitFor(label,fn,seconds=75){
  const until=Date.now()+seconds*1000;
  while(Date.now()<until){
    const value=await fn();
    if(value)return value;
    await sleep(200);
  }
  throw Error('Timeout: '+label);
}
const {apiKey}=await request('POST','/applications',201,null,{name:'Resilience'});
const foreign=(await request('POST','/applications',201,null,{name:'Unrelated'})).apiKey;
async function route(name){
  const type='test.'+name;
  await request('POST','/event-types',201,apiKey,{name:type});
  const e=await request('POST','/endpoints',201,apiKey,{url:'http://mock-receiver:8082/'+name,eventTypes:[type]});
  assert.match(e.id,/^[a-f0-9-]{36}$/);
  return {id:e.id,publish:async()=>{
    const event=await request('POST','/events',202,apiKey,{type,data:{test:name}},randomUUID());
    const list='/deliveries?eventId='+event.eventId;
    const read=async()=>(await request('GET',list,200,apiKey))[0];
    const job=await read();
    return {id:job.id,read,until:state=>waitFor(name+' '+state,async()=>(await read()).status===state,110)};
  }};
}

// Replay a nonretryable failure. Repeating the key cannot add another attempt.
const once=await route('once');
const failed=await once.publish();
await failed.until('FAILED');
const path='/deliveries/'+failed.id;
const replay=key=>request('POST',path+'/replay',202,apiKey,undefined,key);
await request('POST',path+'/replay',404,foreign,undefined,'x');
await Promise.all([replay('one'),replay('one')]);
await failed.until('DELIVERED');
await replay('one');
await request('POST',path+'/replay',409,apiKey,undefined,'two');
assert.deepEqual((await request('GET',path+'/attempts',200,apiKey)).map(a=>a.httpStatus),[401,200]);
console.log('Replay, authorization and deduplication passed');

// Test with ENDPOINT_RPS=2 and a single endpoint.
const success=await route('success');
const start=Date.now();
const burst=await Promise.all(Array.from({length:8},()=>success.publish()));
const trace=lastTrace;
await Promise.all(burst.map(j=>j.until('DELIVERED')));
assert.ok(Date.now()-start>=1900,'8 requests in fewer than four fixed windows');
console.log('Rate limit passed',Date.now()-start);

const recover=await route('recover');
const probe=await recover.publish();
await waitFor('circuit open',()=>sql("SELECT blocked_until>now() FROM management.endpoints WHERE id='"+recover.id+"'")==='t');
const opened=Date.now();
const isolated=await success.publish();
await isolated.until('DELIVERED');
assert.equal((await probe.read()).attempts,3);
await probe.until('DELIVERED');
assert.ok(Date.now()-opened>8000);
assert.equal(sql("SELECT failures FROM management.endpoints WHERE id='"+recover.id+"'"),'0');
console.log('Breaker, isolation and recovery passed');

const json=async(url,headers={})=>{
  const r=await fetch(url,{headers});
  if(!r.ok)return null;
  return r.json();
};
await waitFor('prometheus targets',async()=>{
  const result=await json('http://127.0.0.1:9090/api/v1/query?query=up');
  return result?.data.result.filter(x=>x.metric.job==='relay'&&x.value[1]==='1').length===2;
});
for(const name of ['relay_events_total','relay_attempts_total']){
  const r=await json('http://127.0.0.1:9090/api/v1/query?query='+name);
  assert.ok(Number(r.data.result[0].value[1])>0);
}
const credentials=Buffer.from('admin:'+(process.env.GRAFANA_PASSWORD||'relay-local')).toString('base64');
await waitFor('Grafana dashboard',async()=>(await json('http://127.0.0.1:3000/api/dashboards/uid/relay-overview',
  {Authorization:'Basic '+credentials}))?.dashboard.panels.length===8);
console.log('OBSERVABILITY_OK two targets and eight panels');
console.log('Trace ID from API',trace);
assert.match(trace,/^[a-f0-9]{32}$/);
const handoff=sql("SELECT o.traceparent,j.traceparent FROM management.outbox o JOIN delivery.jobs j ON j.id=o.job_id WHERE j.endpoint_id='"+success.id+"' AND split_part(o.traceparent,'-',2)='"+trace+"'");
console.log('Handoff',handoff);
const inspect=async()=>{
  const result=await json('http://127.0.0.1:16686/api/traces/'+trace);
  const names=result?.data?.[0]?.spans.map(x=>x.operationName)||[];
  return names;
};
console.log('Recorded spans',await inspect());
console.log('Jaeger services',(await json('http://127.0.0.1:16686/api/services'))?.data);

const slow=await route('slow');
const pending=await slow.publish();
await pending.until('RUNNING');
compose('kill','-s','SIGKILL','delivery');
assert.equal((await pending.read()).status,'RUNNING');
compose('start','delivery');
await pending.until('DELIVERED');
console.log('Expired worker lease recovered');

compose('stop','-t','10','kafka');
try{
  const queued=await success.publish();
  await sleep(1500);
  assert.equal((await queued.read()).status,'QUEUED');
  compose('start','kafka');
  await queued.until('DELIVERED');
}finally{
  compose('start','kafka');
}
console.log('RECOVERY_OK replay, rate, circuit, worker crash and Kafka restart');
assert.equal(handoff.split('|')[1].split('-')[1],trace);
const names=await inspect();
console.log('Final trace',names);
for(const stage of ['event.accept','relay.delivery.requested publish','relay.delivery.requested consume','webhook.post']){
  assert.ok(names.includes(stage),'Missing span: '+stage);
}
console.log('TRACE_OK all four spans');
