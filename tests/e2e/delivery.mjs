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

const {apiKey} = await request('POST','/applications',201,null,{name:'Delivery test'});
const other = await request('POST','/applications',201,null,{name:'Isolated'});
const type = 'booking.confirmed';
const event = {type, data:{bookingId:123,amount:8500,currency:'INR'}};
await request('POST','/event-types',201,apiKey,{name:type});
const endpoints = {};
for (const route of ['success','flaky','unauthorized']) {
  const endpoint = await request('POST','/endpoints',201,apiKey,{
    url:'http://mock-receiver:8082/'+route,eventTypes:[type]
  });
  endpoints[endpoint.id]=route;
}
await request('POST','/events',400,apiKey,event);
await request('POST','/events',400,apiKey,{...event,type:'booking.invalid'},'unknown');
const publish = () => request('POST','/events',202,apiKey,event,'reservation-123');
const [first,second] = await Promise.all([publish(),publish()]);
assert.deepEqual(first,second);
assert.equal(first.deliveryCount,3);
await request('POST','/events',409,apiKey,{type,data:{bookingId:999}},'reservation-123');
await request('GET','/events/'+first.eventId,404,other.apiKey);
assert.deepEqual(await request('GET','/events/'+first.eventId,200,apiKey),first);
const list='/deliveries?eventId='+first.eventId;
assert.deepEqual(await request('GET',list,200,other.apiKey),[]);
let jobs;
for(let tick=0; tick<100; tick++){
  jobs=await request('GET',list,200,apiKey);
  assert.equal(jobs.length,3);
  if(jobs.every(j=>['DELIVERED','FAILED'].includes(j.status))) break;
  if(tick%10===0) console.log(jobs.map(j=>j.status));
  await new Promise(resolve=>setTimeout(resolve,1000));
}
for(const job of jobs){
  const route=endpoints[job.endpointId];
  const history='/deliveries/'+job.id+'/attempts';
  const attempts=await request('GET',history,200,apiKey);
  console.log(route,job.status,attempts.map(a=>a.httpStatus));
  assert.equal(job.status,route==='unauthorized'?'FAILED':'DELIVERED');
  assert.deepEqual(attempts.map(a=>a.httpStatus),{success:[200],flaky:[500,500,200],unauthorized:[401]}[route]);
  await request('GET',history,404,other.apiKey);
}
console.log('Concurrent publishing, tenant isolation, Kafka fan-out and HTTP retries passed.');
