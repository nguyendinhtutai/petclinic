# PetClinic Multi-Cloud

Ứng dụng quản lý phòng khám thú y. Gateway, customers và billing chạy trên AWS. Vets, visits và appointments chạy trên GCP. Sáu project Spring Boot build độc lập bằng Maven Wrapper, dùng Java 17. Gateway phục vụ giao diện HTML, CSS và JavaScript.

## Bản demo online

Bản demo dùng HTTPS trên hostname mặc định của CloudFront. Chọn **Đăng nhập người dùng** để xem thú cưng và lịch khám gắn với tài khoản, hoặc **Đăng nhập shop** để quản lý phòng khám. Người dùng và shop đều có thể tự tạo tài khoản; shop có thể đăng nhập và sử dụng khu vực quản lý ngay sau khi đăng ký. Hồ sơ QR mẫu có thể mở trực tiếp. [Mở PetClinic](https://dzt96yve7nhex.cloudfront.net/) · [Hồ sơ thú cưng mẫu](https://dzt96yve7nhex.cloudfront.net/pet/PET-000001)

Smoke qua website đạt 7/7, gồm đọc dữ liệu từ hai cloud, đặt lịch và tải hóa đơn PDF. [Kết quả AWS](docs/evidence/aws-deployment.md) · [Kết quả GCP](docs/evidence/gcp-deployment.md)

## Chạy local

Cần Docker Desktop hoặc Docker Engine có Compose. Chạy tại Git root. Ví dụ dưới đây dùng Git Bash, Linux hoặc macOS.

```bash
cp tools/local/.env.example tools/local/.env
docker compose --env-file tools/local/.env -f tools/local/docker-compose.yml --profile qr up --build -d --wait
```

Mở PetClinic và đăng nhập bằng tài khoản shop mẫu `nhanvien` hoặc người dùng mẫu `khachhang`, cùng mật khẩu `CHANGE_ME` trên máy local. Nếu đã có file `tools/local/.env` từ bản trước, thêm các dòng `CLINIC_LOGIN_*` và `CLINIC_CUSTOMER_*` còn thiếu từ file mẫu. `API_KEY` trong file local dùng cho giao tiếp giữa dịch vụ và smoke test. PostgreSQL tạo năm database khi khởi tạo volume và Flyway nạp dữ liệu mẫu. [Mở localhost](http://localhost:8080)

Để bật đăng nhập Google, đặt `GOOGLE_CLIENT_ID` trong `tools/local/.env` bằng OAuth 2.0 Client ID loại Web và thêm các origin website sử dụng (ví dụ `http://localhost:8080`, `https://localhost:8443`) vào danh sách Authorized JavaScript origins của Google. Để bật quên mật khẩu, bật xác minh 2 bước cho tài khoản Gmail gửi thư, tạo App Password rồi điền `SMTP_USERNAME`, `SMTP_PASSWORD` và `MAIL_FROM` (địa chỉ Gmail gửi thư); đặt `CLINIC_PUBLIC_BASE_URL` thành địa chỉ mà người dùng mở được để liên kết khôi phục mật khẩu trỏ đúng về website. Để trống các thông tin này sẽ tắt chức năng tương ứng. Không đưa thông tin xác thực thật vào Git.

Profile `qr` mở thêm HTTPS tại `https://localhost:8443` bằng Caddy với CA cục bộ. Để thử QR trong trình duyệt, dùng CA local của Caddy hoặc dùng một domain HTTPS hợp lệ. Trên điện thoại, đặt PUBLIC_DOMAIN thành hostname HTTPS mà điện thoại truy cập được. QR mẫu liên kết tới `/pet/PET-000001`.

```bash
export API_KEY=CHANGE_ME
bash tests/smoke-test.sh
docker compose --env-file tools/local/.env -f tools/local/docker-compose.yml --profile qr down
```

Smoke cần Python 3. Đổi API_KEY theo giá trị local và đặt BASE_URL nếu đổi cổng. Lệnh `down` giữ dữ liệu trong volume. Để build hoặc kiểm thử riêng, vào thư mục service rồi chạy `sh ./mvnw clean verify` hoặc `.\mvnw.cmd clean verify` trên Windows. Customers và appointments dùng Docker khi chạy test tích hợp.

## Triển khai hai cloud

Khu vực shop có hồ sơ chủ nuôi và thú cưng, ghi lượt khám, quản lý lịch, hóa đơn chi tiết và bảng tổng quan. Trong **Thú cưng của tôi**, người dùng thêm thú cưng vào tài khoản, đặt hoặc hủy lịch khám và xem hóa đơn của từng thú cưng. [Các luồng demo](docs/connectivity-test.md)

- [AWS EKS và RDS](docs/aws-setup.md)
- [GCP GKE và Cloud SQL](docs/gcp-setup.md)
- [Build và push image](docs/images.md)
- [Kiểm tra kết nối](docs/connectivity-test.md) và [kiểm tra bảo mật](docs/security-test.md)
- [Hợp đồng API](docs/api-contract.md), [quy ước](docs/conventions.md), [dữ liệu mẫu](docs/sample-data.md) và [giả định](docs/assumptions.md)
- [Kế hoạch kiểm thử](tests/test-tracking.md)
- [Kết quả kiểm thử local](docs/evidence/local-verification.md) và [danh sách file](docs/evidence/file-list.txt)
