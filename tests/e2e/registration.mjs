import assert from 'node:assert/strict';

const base = 'http://127.0.0.1:8080/api/v1';
async function request(method, path, status, key, payload) {
  const headers = { 'Content-Type': 'application/json' };
  if (key) headers.Authorization = 'Bearer ' + key;
  const response = await fetch(base + path, { method, headers, body: JSON.stringify(payload) });
  assert.equal(response.status, status, method + ' ' + path + ' returned ' + response.status);
  if (status !== 204 && response.ok) return response.json();
}

const first = await request('POST', '/applications', 201, null, {name: 'Flight Booking'});
const other = await request('POST', '/applications', 201, null, {name: 'Second app'});
const key = first.apiKey;
assert.ok(key && other.apiKey && key !== other.apiKey);
await request('GET', '/endpoints', 401);
await request('GET', '/endpoints', 401, 'invalid');
assert.deepEqual(await request('GET', '/applications', 200, key), [{id: first.id, name: first.name}]);
const name = 'booking.confirmed';
const cancelled = 'booking.cancelled';
await request('POST', '/event-types', 201, key, {name});
await request('POST', '/event-types', 409, key, {name});
await request('POST', '/event-types', 201, other.apiKey, {name: cancelled});
const url = 'http://mock-receiver:8082/flaky';
await request('POST', '/endpoints', 400, key, {url, eventTypes: [cancelled]});
assert.deepEqual(await request('GET', '/endpoints', 200, key), []);
const {signingSecret, ...endpoint} = await request('POST', '/endpoints', 201, key, {url, eventTypes: [name]});
assert.equal(signingSecret.length, 64);
assert.deepEqual(endpoint.eventTypes, [name]);
const path = '/endpoints/' + endpoint.id;
await request('PATCH', path, 404, other.apiKey, {enabled: false});
await request('PATCH', path, 400, key, {enabled: false, eventTypes: [name, cancelled]});
assert.deepEqual(await request('GET', '/endpoints', 200, key), [endpoint]);
assert.deepEqual(await request('GET', '/endpoints', 200, other.apiKey), []);
await request('POST', '/event-types', 201, key, {name: cancelled});
const changed = await request('PATCH', path, 200, key, {eventTypes: [cancelled]});
assert.deepEqual(changed.eventTypes, [cancelled]);
await request('DELETE', path, 204, key);
assert.equal((await request('GET', '/endpoints', 200, key))[0].enabled, false);
console.log('Registration, isolation, subscription rollback and disable checks passed.');
