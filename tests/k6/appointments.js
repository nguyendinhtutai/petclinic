import http from 'k6/http';
import exec from 'k6/execution';
import { check } from 'k6';
import { auth, base, status } from './common.js';
export { options } from './common.js';

export default function () {
  const index = exec.scenario.iterationInTest;
  const date = new Date(Date.now() + (30 + index) * 86400000).toISOString().slice(0, 10);
  const query = '/api/appointments/available?vetId=1&petId=1&date=' + date;
  const availability = http.get(base + query, auth);
  if (!status(availability, 200, 'Khung giờ')) return;
  const slot = availability.json().find((item) => item.available);
  if (!check(slot, { 'Có khung trống': (item) => Boolean(item) })) return;
  const created = http.post(base + '/api/appointments',
    JSON.stringify({ petId: 1, vetId: 1, startTime: slot.startTime }), auth);
  if (!status(created, 201, 'Tạo lịch hẹn')) return;
  status(http.patch(base + '/api/appointments/' + created.json('id'),
    JSON.stringify({ status: 'CANCELLED' }), auth), 200, 'Hủy lịch thử');
}
