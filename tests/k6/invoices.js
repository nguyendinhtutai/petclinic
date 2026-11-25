import http from 'k6/http';
import { check } from 'k6';
import { auth, base, status } from './common.js';
export { options } from './common.js';

export default function () {
  const day = new Date().toISOString().slice(0, 10);
  const visit = http.post(base + '/api/visits',
    JSON.stringify({ petId: 1, visitDate: day, description: 'Lượt khám k6' }), auth);
  if (!status(visit, 201, 'Tạo lượt khám riêng')) return;
  const invoice = http.post(base + '/api/invoices',
    JSON.stringify({ visitId: visit.json('id'), items: [{ priceId: 1, quantity: 2 }] }), auth);
  if (!status(invoice, 201, 'Tạo hóa đơn')) return;
  check(invoice, { 'Tổng tiền 300000 VND': (result) => result.json('total') === 300000 });
}
