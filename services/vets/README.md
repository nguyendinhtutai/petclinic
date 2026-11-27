# vets

JDK 17. Đặt SERVER_PORT=8083, API_KEY, DB_HOST, DB_PORT, DB_NAME=vets, DB_USER, DB_PASSWORD và DB_SSLMODE (disable cho local) rồi chạy `sh ./mvnw spring-boot:run` trên Linux/macOS hoặc `.\mvnw.cmd spring-boot:run` trong PowerShell. Chạy test bằng `sh ./mvnw test` hoặc `.\mvnw.cmd test`.

API bác sĩ: `GET /api/vets` liệt kê, `GET /api/vets/{id}` xem chi tiết, `POST /api/vets` tạo mới và `PUT /api/vets/{id}` cập nhật. Body tạo/cập nhật gồm `name` và danh sách `specialties`, ví dụ `{"name":"An Nguyễn","specialties":["Nội khoa","Da liễu"]}`.
