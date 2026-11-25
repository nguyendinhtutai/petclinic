import http from 'k6/http';
import { check } from 'k6';
import { auth, base, status } from './common.js';
export { options } from './common.js';

export default function () {
  const response = http.get(base + '/api/pet-details/' + (__ENV.PET_CODE || 'PET-000001'), auth);
  if (status(response, 200, 'Chi tiết thú cưng')) {
    check(response, { 'Lịch sử từ visits khả dụng': (data) => data.json('visitsAvailable') === true });
  }
}
