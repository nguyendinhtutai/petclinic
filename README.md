# PetClinic Multi-Cloud

Ứng dụng quản lý phòng khám thú y. Gateway, customers và billing chạy trên AWS. Vets, visits và appointments chạy trên GCP. Sáu project Spring Boot build độc lập bằng Maven Wrapper, dùng Java 17. Gateway phục vụ giao diện HTML, CSS và JavaScript.

## Chạy local

Cần Docker Desktop hoặc Docker Engine có Compose. Chạy tại Git root. Ví dụ dưới đây dùng Git Bash, Linux hoặc macOS.

```bash
cp tools/local/.env.example tools/local/.env
docker compose --env-file tools/local/.env -f tools/local/docker-compose.yml --profile qr up --build -d --wait
```

Mở [http://localhost:8080](http://localhost:8080) và nhập giá trị API_KEY trong file local. Mẫu `CHANGE_ME` dùng cho demo loopback. PostgreSQL tạo năm database khi khởi tạo volume và Flyway nạp dữ liệu mẫu.

Profile `qr` mở thêm HTTPS tại `https://localhost:8443` bằng Caddy với CA cục bộ. Để thử QR trong trình duyệt, dùng CA local của Caddy hoặc dùng một domain HTTPS hợp lệ. Trên điện thoại, đặt PUBLIC_DOMAIN thành hostname HTTPS mà điện thoại truy cập được. QR mẫu liên kết tới `/pet/PET-000001`.

```bash
export API_KEY=CHANGE_ME
bash tests/smoke-test.sh
docker compose --env-file tools/local/.env -f tools/local/docker-compose.yml --profile qr down
```

Smoke cần Python 3. Đổi API_KEY theo giá trị local và đặt BASE_URL nếu đổi cổng. Lệnh `down` giữ dữ liệu trong volume. Để build hoặc kiểm thử riêng, vào thư mục service rồi chạy `sh ./mvnw clean verify` hoặc `.\mvnw.cmd clean verify` trên Windows. Customers và appointments dùng Docker khi chạy test tích hợp.

## Triển khai hai cloud

- [AWS EKS và RDS](docs/aws-setup.md)
- [GCP GKE và Cloud SQL](docs/gcp-setup.md)
- [Build và push image](docs/images.md)
- [Kiểm tra kết nối](docs/connectivity-test.md) và [kiểm tra bảo mật](docs/security-test.md)
- [Hợp đồng API](docs/api-contract.md), [quy ước](docs/conventions.md), [dữ liệu mẫu](docs/sample-data.md) và [giả định](docs/assumptions.md)
- [Kế hoạch kiểm thử](tests/test-tracking.md)
- [Kết quả kiểm thử local](docs/evidence/local-verification.md) và [danh sách file](docs/evidence/file-list.txt)
