// k6 run -e CUSTOMER=$(scripts/token.sh load) -e OPERATOR=$(scripts/token.sh ops OPERATOR) load/transfers.js
import http from 'k6/http';
import { check } from 'k6';
import { uuidv4 } from './uuid.js';

const API = 'http://localhost:8080/api/v1';
const ACCOUNTS = Number(__ENV.ACCOUNTS || 100);

export const options = {
  scenarios: { transfers: { executor: 'constant-vus', vus: Number(__ENV.VUS || 20), duration: __ENV.DURATION || '45s' } },
  thresholds: { 'checks{scenario:transfers}': ['rate==1'], 'http_req_duration{name:transfer}': ['p(99)<500'] },
  summaryTrendStats: ['med', 'p(95)', 'p(99)', 'max'],
};

function send(token, path, body, name) {
  return http.post(`${API}${path}`, JSON.stringify(body), {
    headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json', 'Idempotency-Key': uuidv4() },
    tags: { name },
  });
}

export function setup() {
  return Array.from({ length: ACCOUNTS }, (_, i) => {
    const id = send(__ENV.CUSTOMER, '/accounts', { name: `Load ${i}`, currency: 'USD' }, 'setup').json('id');
    send(__ENV.OPERATOR, '/deposits', { destinationAccountId: id, amountMinor: 100000000, currency: 'USD' }, 'setup');
    return id;
  });
}

export default function (ids) {
  const from = Math.floor(Math.random() * ids.length);
  const to = (from + 1 + Math.floor(Math.random() * (ids.length - 1))) % ids.length;
  const response = send(__ENV.CUSTOMER, '/transfers',
    { sourceAccountId: ids[from], destinationAccountId: ids[to], amountMinor: 1, currency: 'USD' }, 'transfer');
  check(response, { 'transfer created': (r) => r.status === 201 });
}
