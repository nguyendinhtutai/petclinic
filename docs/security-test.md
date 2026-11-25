# Kiểm tra bảo mật

Chạy trên môi trường demo được cấp quyền. Smoke kiểm tra khóa, health, dữ liệu công khai và lỗi chức năng.

| Kiểm tra | Kỳ vọng |
| --- | --- |
| GET /api/owners thiếu hoặc sai X-API-Key | 401 UNAUTHORIZED |
| GET /api/public/pets/PET-000001 không có khóa | 200. Payload loại thông tin chủ nuôi và ID nội bộ |
| GET /actuator/health không có khóa | 200 khi service healthy |
| Secret mẫu | Chỉ chứa CHANGE_ME. Áp dụng Secret riêng trên từng cluster |
| TLS giữa hai cloud | Chứng chỉ công khai hợp lệ cho hostname đích |
| PostgreSQL | Endpoint private. Chỉ pod hoặc node được phép mới kết nối cổng 5432 |
| Container | UID/GID 10001. Capability được bỏ trong manifest |
| Dữ liệu demo | Hồ sơ, lượt khám và số điện thoại đều là dữ liệu mẫu |

Kiểm tra trạng thái Ingress và certificate với hostname thực, ghi kết quả đã lược bỏ thông tin định danh và khóa vào `docs/evidence/`.
