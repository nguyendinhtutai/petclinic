# customers

JDK 17. Đặt SERVER_PORT=8081, API_KEY, DB_HOST, DB_PORT, DB_NAME=customers, DB_USER, DB_PASSWORD, DB_SSLMODE (disable cho local) và PUBLIC_DOMAIN rồi chạy `sh ./mvnw spring-boot:run` trên Linux/macOS hoặc `.\mvnw.cmd spring-boot:run` trong PowerShell. Chạy test bằng `sh ./mvnw test` hoặc `.\mvnw.cmd test`.

Các test tích hợp cần Docker để chạy PostgreSQL qua Testcontainers.
