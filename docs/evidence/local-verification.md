# Kết quả kiểm thử local

Ngày 25/11/2026, giờ UTC+07.

| Maven Wrapper clean verify | Số test đạt |
| --- | ---: |
| customers | 3 |
| vets | 1 |
| visits | 1 |
| appointments | 2 |
| billing | 4 |
| gateway | 4 |
| **Tổng** | **15** |

Maven Wrapper chạy trên Windows với JDK 24 và biên dịch bằng `--release 17`. Docker build và chạy bằng Java 17. Các test PostgreSQL qua Testcontainers chạy đầy đủ. Ca đồng thời của appointments xác nhận một request trả 201 và request còn lại trả 409. Test PDF đọc lại tiêu đề và tên chủ nuôi tiếng Việt từ file. Test gateway xác nhận lỗi 504 khi upstream ngừng gửi nội dung sau khi đã gửi header.

Compose dựng và khởi chạy sáu service, PostgreSQL và Caddy. Smoke HTTP đạt 7/7 mục. Đường QR qua HTTPS giữ nguyên scheme trong chuyển hướng khi dùng CA local của Caddy. Khi dừng visits, smoke đạt 5/5 mục trong chế độ gián đoạn. Cả API hồ sơ nội bộ và công khai vẫn trả 200 với danh sách lượt khám rỗng và cờ visitsAvailable=false. Sau khi khởi động lại visits, endpoint công khai trả visitsAvailable=true. Gateway được xác minh chạy với UID 10001 trên Temurin 17.

Chrome headless ở 360–390 px kiểm tra tạo chủ nuôi và thú cưng, xem QR, xem hồ sơ, danh sách bác sĩ, đặt và hủy lịch, khung đã đặt bị khóa, lập hóa đơn, tải PDF và mở trang hồ sơ công khai.

| Kịch bản k6 trên mạng Compose | Lượt | HTTP p95 |
| --- | ---: | ---: |
| Danh sách chủ nuôi | 12 | 71,77 ms |
| Chi tiết thú cưng | 12 | 71,73 ms |
| Đặt lịch và hủy lịch | 12 | 66,10 ms |
| Tạo hóa đơn | 12 | 131,32 ms |

Mỗi kịch bản chạy 3 VU, đạt 100% check và 0% HTTP thất bại. Kubeconform xác thực 20 tài nguyên chuẩn. Ba BackendConfig của GKE cần xác minh trên cluster có CRD tương ứng. Kiểm tra Ingress, registry và kết nối AWS–GCP cần tài nguyên cloud và DNS thực tế.

## Luồng quản lý mở rộng ngày 27/11/2026

- Maven đạt 15/15 bài kiểm thử cho Appointments, Billing và Gateway. Appointments chạy migration và truy vấn trên PostgreSQL 16. Billing kiểm tra cùng bộ lọc cho hóa đơn cũ và mới.
- Smoke Compose đạt 7/7. Chrome kiểm tra trang chủ desktop và mobile, hồ sơ và QR, sửa/xóa một chủ nuôi mẫu, tạo lượt khám và hóa đơn, lọc lịch và hóa đơn, tải PDF, khách tự đặt lịch và xem hóa đơn của mình.
- Hai yêu cầu đặt trùng trả HTTP 409 với thông báo riêng cho bác sĩ và thú cưng. Tắt Visits trong Compose làm trạng thái GCP báo gián đoạn, hồ sơ AWS và QR vẫn hoạt động. Visits đã được khởi động lại sau kiểm thử.
