# gateway

JDK 17. Đặt SERVER_PORT=8080, API_KEY, CUSTOMERS_URL, VETS_URL, VISITS_URL, APPOINTMENTS_URL, BILLING_URL rồi chạy `sh ./mvnw spring-boot:run` trên Linux/macOS hoặc `.\mvnw.cmd spring-boot:run` trong PowerShell. Chạy test bằng `sh ./mvnw test` hoặc `.\mvnw.cmd test`.

Đặt `CLINIC_LOGIN_USERNAME` và `CLINIC_LOGIN_PASSWORD_HASH` để bật tài khoản nhân viên. Phiên hết hạn sau 30 phút không hoạt động hoặc khi gateway khởi động lại. Cookie dùng HTTPS theo mặc định. Khi thử bằng HTTP trực tiếp trên localhost, đặt `CLINIC_SESSION_SECURE=false`.

Tạo hash PBKDF2-HMAC-SHA256 bằng Python 3. Script hỏi mật khẩu trực tiếp và trả về giá trị `salt:hash` mã hóa Base64.

```bash
python -c 'import base64, getpass, hashlib, secrets; salt=secrets.token_bytes(16); password=getpass.getpass("Mat khau: ").encode(); hashed=hashlib.pbkdf2_hmac("sha256", password, salt, 600000); print(":".join(base64.b64encode(part).decode() for part in (salt, hashed)))'
```

Trên EKS, cấu hình hai giá trị trong Secret `petclinic-login` theo mẫu AWS và restart Deployment gateway khi thay tài khoản quản trị. Tài khoản quản trị đăng nhập qua lối **Shop** và tiếp tục quản lý dữ liệu phòng khám trước đây. Shop tự đăng ký đăng nhập bằng email và dùng khu riêng có chủ nuôi, thú cưng, bác sĩ, lượt khám, lịch hẹn, hóa đơn và QR thanh toán riêng. Hồ sơ chủ nuôi do shop tạo trong khu này phục vụ công việc của shop. Tài khoản người dùng đăng ký ngoài trang chủ tiếp tục dùng hồ sơ của họ trong phòng khám chính.

Gateway chọn khu dữ liệu từ phiên đăng nhập. Các service dùng schema PostgreSQL của shop và khởi tạo schema khi có truy cập đầu tiên. Cập nhật năm service dữ liệu trước Gateway và giữ cùng khóa API liên cloud. Mã xác thực nội bộ của shop đi theo yêu cầu qua hai cloud. Backend phiên bản cũ từ chối mã này, nên khi rollback các service thì phải rollback Gateway trước. Không cần database hoặc cluster mới. Shop chỉ truy cập dữ liệu được tạo trong khu riêng, dữ liệu phòng khám trước đây được giữ trong schema chính. QR thú cưng của shop dùng liên kết có chữ ký theo hồ sơ.

Người dùng có thể tự đăng ký. Hệ thống tạo hồ sơ chủ nuôi mới cùng tài khoản trong một giao dịch PostgreSQL của service customers. Người dùng tự thêm thú cưng vào hồ sơ gắn với phiên đăng nhập và có thể đặt, xem hoặc hủy lịch của thú cưng đó. Tài khoản khách mẫu gắn với một hồ sơ đã có có thể cấu hình qua `CLINIC_CUSTOMER_USERNAME`, `CLINIC_CUSTOMER_PASSWORD_HASH` và `CLINIC_CUSTOMER_OWNER_ID`. Các lời gọi máy với `X-API-Key` tiếp tục dùng đường dẫn API hiện tại.
