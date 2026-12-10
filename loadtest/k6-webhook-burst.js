import http from 'k6/http';
import { check, sleep } from 'k6';

// Usage:
//   k6 run -e SERVICE_KEY=svc_xxxxx loadtest/k6-webhook-burst.js
export const options = {
  scenarios: {
    duplicate_burst: {
      executor: 'constant-arrival-rate',
      rate: 50,
      timeUnit: '1s',
      duration: '20s',
      preAllocatedVUs: 20,
      maxVUs: 50,
    },
  },
  thresholds: {
    http_req_failed: ['rate<0.01'],
    http_req_duration: ['p(95)<250'],
  },
};

const BASE_URL = __ENV.BASE_URL || 'http://localhost:8080';
const SERVICE_KEY = __ENV.SERVICE_KEY || 'replace-with-service-key';

export default function () {
  const bucket = __VU % 5; // 5 distinct fingerprints across concurrent VUs
  const payload = JSON.stringify({
    title: `High latency on shard-${bucket}`,
    description: 'k6 burst alert simulation',
    severity: bucket === 0 ? 'CRITICAL' : 'HIGH',
    fingerprint: `k6-shard-${bucket}`,
  });

  const res = http.post(`${BASE_URL}/api/webhooks/alerts/${SERVICE_KEY}`, payload, {
    headers: { 'Content-Type': 'application/json' },
  });

  check(res, {
    'accepted 202': (r) => r.status === 202,
  });
  sleep(0.1);
}
