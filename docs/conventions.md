# Quy ước PetClinic

| Service | Cloud | Cổng | Database |
| --- | --- | --- | --- |
| gateway | AWS | 8080 | |
| customers | AWS | 8081 | customers |
| visits | GCP | 8082 | visits |
| vets | GCP | 8083 | vets |
| appointments | GCP | 8084 | appointments |
| billing | AWS | 8085 | billing |

Cấu hình bằng `SERVER_PORT`, `API_KEY`, `PUBLIC_DOMAIN` (hostname), `DB_HOST`, `DB_PORT`, `DB_NAME`, `DB_USER`, `DB_PASSWORD` và các URL `CUSTOMERS_URL`, `VISITS_URL`, `VETS_URL`, `APPOINTMENTS_URL`, `BILLING_URL`. Local có thể dùng hostname kèm cổng cho PUBLIC_DOMAIN. `DB_SSLMODE` chọn chế độ TLS PostgreSQL.

Dữ liệu ngày dùng ISO-8601. Lịch vận hành theo UTC+07:00. Tiền là số nguyên VND. Mỗi service sở hữu database riêng. Kết nối upstream có timeout đọc/kết nối 3 giây. Các múi giờ có offset được chuẩn hóa khi kiểm tra giờ hẹn.
