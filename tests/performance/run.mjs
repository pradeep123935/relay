import assert from 'node:assert/strict';

const base = 'http://127.0.0.1:8080/api/v1';
async function request(method, path, status, key, payload, token) {
  const headers = { 'Content-Type': 'application/json' };
  if (token) headers['Idempotency-Key'] = token;
  if (key) headers.Authorization = 'Bearer ' + key;
  const response = await fetch(base + path, { method, headers, body: JSON.stringify(payload) });
  assert.equal(response.status, status, method + ' ' + path + ' returned ' + response.status);
  if (status !== 204 && response.ok) return response.json();
}

import {execFileSync} from 'node:child_process';
const workers=Number(process.argv[2] || 4);
assert.ok(Number.isInteger(workers)&&workers>=1&&workers<=32);
const docker=(...args)=>execFileSync('docker',args,{encoding:'utf8'}).trim();
const sql=q=>docker('compose','exec','-T','postgres','psql','-U','relay','-At','-v','ON_ERROR_STOP=1','-c',q);
const {apiKey,id}=await request('POST','/applications',201,null,{name:'Benchmark '+workers});
assert.match(id,/^[a-f0-9-]{36}$/);
await request('POST','/event-types',201,apiKey,{name:'bench.created'});
await request('POST','/endpoints',201,apiKey,{url:'http://mock-receiver:8082/bench',eventTypes:['bench.created']});
const run=sql("select count(*) from delivery.jobs where application_id='"+id+"'");
assert.equal(run,'0');
execFileSync('docker',['run','--rm','--network','host','-e','KEY','-e','WORKERS','-i','grafana/k6:1.0.0','run','--quiet','-'],{
  input:(await import('node:fs')).readFileSync('tests/performance/publish.js'),
  env:{...process.env,KEY:apiKey,WORKERS:String(workers)},stdio:['pipe','inherit','inherit']
});
for(let i=0;i<100;i++){
  const count=Number(sql("select count(*) from delivery.jobs where application_id='"+id+"' and status='DELIVERED'"));
  if(count===240)break;
  if(i===99)throw Error('Delivered '+count+' of 240');
  await new Promise(r=>setTimeout(r,1000));
}
const result=sql(`SELECT json_build_object('workers',${workers},'completed',count(*),
 'completed_per_s',count(*)/extract(epoch from max(a.finished_at)-min(e.created_at)),
 'p95_ms',percentile_cont(.95) within group(order by 1000*extract(epoch from a.finished_at-e.created_at)),
 'p99_ms',percentile_cont(.99) within group(order by 1000*extract(epoch from a.finished_at-e.created_at)))
 FROM management.events e JOIN delivery.jobs j ON j.event_id=e.id
 JOIN delivery.attempts a ON a.job_id=j.id WHERE e.application_id='${id}' AND a.outcome='DELIVERED'`);
console.log('DB_RESULT',result);
