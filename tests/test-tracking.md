# Theo dõi kiểm thử

| Phạm vi | Công cụ | Kỳ vọng |
| --- | --- | --- |
| Customers | Maven, Testcontainers | 20 mã duy nhất khi tạo song song, đọc đúng, 404, 401 |
| Vets, visits | Maven | Chuyên môn đúng, từ chối pet không tồn tại |
| Appointments | Maven, Testcontainers | Chặn trùng bác sĩ và thú cưng, hủy rồi đặt lại, một request thắng khi ghi song song |
| Billing | Maven, MockMvc | Tổng, 409, 404, PDF có chữ tiếng Việt |
| Gateway | Maven, MockMvc | Định tuyến, xác thực, chuyển hướng QR, visits thất bại vẫn 200 |
| Luồng local | Compose, smoke-test.sh | Cả ứng dụng và các đường đi giữa 6 service |
| Tải | k6 | 4 kịch bản, 3 VU, 12 lượt mỗi kịch bản, p95 dưới 2,5 giây |
| EKS và GKE | Smoke qua URL CloudFront, xác thực API qua Cloud Run | Kết nối hai chiều qua HTTPS, QR trỏ về website |

Chạy từng kịch bản với `k6 run tests/k6/owners.js`, `pet-details.js`, `appointments.js` và `invoices.js`. Mỗi kịch bản đọc BASE_URL và API_KEY. Hai kịch bản ghi dùng môi trường thử nghiệm, vì tạo dữ liệu lượt khám, hóa đơn và lịch hẹn đã hủy.
