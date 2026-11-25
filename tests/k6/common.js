import { check } from 'k6';

export const base = (__ENV.BASE_URL || 'http://localhost:8080').replace(/\/$/, '');
if (!__ENV.API_KEY) throw new Error('Đặt API_KEY trước khi chạy k6.');
export const auth = { headers: { 'X-API-Key': __ENV.API_KEY, 'Content-Type': 'application/json' } };
export const options = {
  vus: 3,
  iterations: 12,
  thresholds: { checks: ['rate==1'], http_req_failed: ['rate<0.01'], http_req_duration: ['p(95)<2500'] },
};

export function status(response, expected, name) {
  return check(response, { [name]: (result) => result.status === expected });
}
