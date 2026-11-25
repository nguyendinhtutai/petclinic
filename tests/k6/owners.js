import http from 'k6/http';
import { auth, base, status } from './common.js';
export { options } from './common.js';

export default function () {
  status(http.get(base + '/api/owners', auth), 200, 'Danh sách chủ nuôi');
}
