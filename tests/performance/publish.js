import http from 'k6/http';
import {Trend} from 'k6/metrics';
import {check} from 'k6';
import exec from 'k6/execution';

const latency = new Trend('accept_ms',true);
export const options = {
  vus: 8, iterations: 240, maxDuration: '90s',
  summaryTrendStats: ['avg','p(95)','p(99)'],
  thresholds: { checks: ['rate==1'] }
};
export default function(){
  const res=http.post('http://127.0.0.1:8080/api/v1/events',
    JSON.stringify({type:'bench.created',data:{bookingId:exec.scenario.iterationInTest,amount:8500}}),
    {headers:{Authorization:'Bearer '+__ENV.KEY,'Content-Type':'application/json',
      'Idempotency-Key':'bench-'+exec.scenario.iterationInTest}});
  latency.add(res.timings.duration);
  check(res,{'one job accepted':r=>r.status===202&&r.json('deliveryCount')===1});
}
export function handleSummary(data){
  return {stdout:'K6_RESULT '+JSON.stringify({workers:__ENV.WORKERS,
    accepted:data.metrics.checks.values.passes,rate:data.metrics.http_reqs.values.rate,
    ms:data.metrics.accept_ms.values})+'\n'};
}
