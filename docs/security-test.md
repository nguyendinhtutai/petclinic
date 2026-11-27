# Kiểm tra bảo mật

Chạy trên môi trường demo được cấp quyền. Smoke kiểm tra khóa, health, dữ liệu công khai và lỗi chức năng.

| Kiểm tra | Kỳ vọng |
| --- | --- |
| GET /api/owners thiếu cả phiên và X-API-Key, hoặc gửi khóa sai | 401 UNAUTHORIZED |
| Đăng nhập với tên và mật khẩu hợp lệ | Cookie `PETCLINIC_SESSION` trên HTTPS có `Secure`, `HttpOnly` và `SameSite=Strict` |
| Ghi dữ liệu bằng cookie phiên thiếu X-CSRF-Token | 403 FORBIDDEN |
| Đăng xuất rồi dùng lại cookie phiên | 401 UNAUTHORIZED |
| Tài khoản người dùng gọi API quản lý hoặc shop chưa được duyệt gọi API quản lý | 403 FORBIDDEN |
| Người dùng tra lịch bằng mã thú cưng của hồ sơ khác | 404 NOT_FOUND |
| Tài khoản shop do người dùng tạo | Chờ quản trị duyệt. Đăng nhập lại để nhận quyền sau khi được duyệt |
| GET /api/public/pets/PET-000001 không có khóa | 200. Payload hiển thị tên gọi của chủ nuôi. Kiểm tra họ tên đầy đủ, số điện thoại, địa chỉ, `pet.id` và `ownerId` đều vắng mặt |
| GET /actuator/health không có khóa | 200 khi service healthy |
| Secret mẫu | Chỉ chứa CHANGE_ME. Áp dụng Secret riêng trên từng cluster |
| TLS giữa hai cloud | Chứng chỉ công khai hợp lệ cho hostname đích |
| PostgreSQL | Endpoint private. Chỉ pod hoặc node được phép mới kết nối cổng 5432 |
| Container | UID/GID 10001. Capability được bỏ trong manifest |
| Dữ liệu demo | Hồ sơ, lượt khám và số điện thoại đều là dữ liệu mẫu |

Kiểm tra trạng thái Ingress và certificate với hostname thực, ghi kết quả đã lược bỏ thông tin định danh và khóa vào `docs/evidence/`.
