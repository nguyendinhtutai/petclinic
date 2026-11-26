# gateway

JDK 17. Đặt SERVER_PORT=8080, API_KEY, CUSTOMERS_URL, VETS_URL, VISITS_URL, APPOINTMENTS_URL, BILLING_URL rồi chạy `sh ./mvnw spring-boot:run` trên Linux/macOS hoặc `.\mvnw.cmd spring-boot:run` trong PowerShell. Chạy test bằng `sh ./mvnw test` hoặc `.\mvnw.cmd test`.

Đặt `CLINIC_LOGIN_USERNAME` và `CLINIC_LOGIN_PASSWORD_HASH` để bật tài khoản nhân viên. Phiên hết hạn sau 30 phút không hoạt động hoặc khi gateway khởi động lại. Cookie dùng HTTPS theo mặc định. Khi thử bằng HTTP trực tiếp trên localhost, đặt `CLINIC_SESSION_SECURE=false`.

Tạo hash PBKDF2-HMAC-SHA256 bằng Python 3. Script hỏi mật khẩu trực tiếp và trả về giá trị `salt:hash` mã hóa Base64.

```bash
python -c 'import base64, getpass, hashlib, secrets; salt=secrets.token_bytes(16); password=getpass.getpass("Mat khau: ").encode(); hashed=hashlib.pbkdf2_hmac("sha256", password, salt, 600000); print(":".join(base64.b64encode(part).decode() for part in (salt, hashed)))'
```

Trên EKS, cấu hình hai giá trị trong Secret `petclinic-login` theo mẫu AWS và restart Deployment gateway khi thay tài khoản quản trị. Tài khoản này đăng nhập qua lối **Shop** và có mục **Duyệt shop**. Chỉ duyệt tài khoản được phép truy cập dữ liệu của cùng phòng khám. Shop đang chờ duyệt chỉ xem được trạng thái. Sau khi duyệt, shop đăng nhập lại để nhận quyền.

Người dùng có thể tự đăng ký. Hệ thống tạo hồ sơ chủ nuôi mới cùng tài khoản trong một giao dịch PostgreSQL của service customers. Người dùng chỉ xem thú cưng và lịch đã đặt của hồ sơ gắn với tài khoản. Phòng khám có thể thêm thú cưng cho hồ sơ mới từ bảng quản lý. Tài khoản khách mẫu gắn với một hồ sơ đã có có thể cấu hình qua `CLINIC_CUSTOMER_USERNAME`, `CLINIC_CUSTOMER_PASSWORD_HASH` và `CLINIC_CUSTOMER_OWNER_ID`. Các lời gọi máy với `X-API-Key` tiếp tục dùng đường dẫn API hiện tại.
