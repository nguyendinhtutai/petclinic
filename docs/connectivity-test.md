# Kiểm tra kết nối

Dùng dữ liệu mẫu và đặt `API_KEY` trong môi trường của shell. Với bản demo chưa có tên miền riêng, lấy `WebHostname` từ output của stack `petclinic-edge` và dùng URL HTTPS tương ứng làm `BASE_URL`. Bài smoke tạo lượt khám, hóa đơn và lịch hẹn đã hủy.

```bash
export BASE_URL="https://$WEB_HOSTNAME"
bash tests/smoke-test.sh
```

| Phép thử | Đường đi | Kỳ vọng |
| --- | --- | --- |
| Chi tiết thú cưng | Gateway AWS → customers AWS và visits GCP | HTTP 200, visitsAvailable=true |
| Ghi lượt khám | Gateway AWS → visits GCP → customers AWS | HTTP 201 |
| Đặt lịch | Gateway AWS → appointments GCP → customers AWS và vets GCP | 201, 409 nếu đặt trùng |
| Tạo hóa đơn | Gateway AWS → billing AWS → visits GCP và customers AWS | 201 và tải PDF |
| QR | Máy khách → CloudFront → ALB nội bộ → gateway | Trang `/pet.html` tải hồ sơ công khai |
| Visits gián đoạn | Gateway AWS → visits GCP lỗi | 200, visits=[] và visitsAvailable=false |

Để thử gián đoạn local, dừng riêng service visits bằng `docker compose stop visits`, đặt `EXPECT_VISITS_AVAILABLE=false` khi chạy smoke rồi khởi động visits bằng `docker compose start visits`. Khi dùng CLI, thêm cùng `-f` và `--env-file` như khi khởi chạy. Khi breaker đã mở thì chờ khoảng 15 giây trước khi kiểm tra phục hồi. Dùng cùng URL web để kiểm tra hồ sơ công khai từ mã QR sau khi luồng liên cloud phục hồi. Ghi thời điểm và kết quả vào `docs/evidence/`.
