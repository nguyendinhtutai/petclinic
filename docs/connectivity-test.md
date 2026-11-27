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

## Thử trên giao diện

1. Trong **Hồ sơ thú cưng**, mở mã `PET-000001`. Kiểm tra thông tin thú cưng và chủ nuôi từ AWS, lịch sử khám từ GCP và mã QR. Mở liên kết công khai để kiểm tra chỉ tên gọi của chủ nuôi được hiện cùng thông tin thú cưng và lịch sử khám.
2. Trong **Lượt khám**, ghi một lượt khám, bấm **Lập hóa đơn cho lượt khám**, chọn dịch vụ. So sánh số lượng, đơn giá, thành tiền và ngày lập giữa chi tiết trên web và PDF.
3. Từ tài khoản người dùng, mở **Thú cưng của tôi**, thêm hồ sơ và đặt lịch cho thú cưng vừa tạo. Trong shop, lọc **Tất cả lịch hẹn** theo ngày, bác sĩ và trạng thái rồi xác nhận. Quay lại tài khoản người dùng, chọn **Hủy lịch** và kiểm tra trạng thái **Đã hủy**. Nếu người khác vừa đặt cùng khung, giao diện hiển thị lỗi trùng bác sĩ hoặc thú cưng và tải lại khung giờ.
4. Trong **Tổng quan**, nút cập nhật kiểm tra health của Customers và Billing trên AWS. Với GCP, gateway gọi các điểm đọc của Vets, Visits và Appointments qua Cloud Run để kiểm tra được cả đường kết nối lẫn service phía sau.

Hóa đơn mới ghi lại ID thú cưng trên AWS. Khi lọc hóa đơn cũ chưa có ID thú cưng, Billing đối chiếu mã lượt khám với GCP.

Trong **Hóa đơn** của shop, quản trị có thể tải lên ảnh QR chuyển khoản PNG hoặc JPEG của phòng khám. Mã xuất hiện trên chi tiết và PDF của hóa đơn chưa thanh toán. Sau khi kiểm tra đã nhận tiền, shop chọn **Xác nhận đã thanh toán**. PetClinic ghi trạng thái do shop cập nhật. Quét mã không đổi trạng thái hóa đơn.

Shop nhập tên và đơn giá một lần qua **Thêm dịch vụ vào bảng giá**. Khi lập hóa đơn, chọn số lượng và hệ thống lấy đơn giá đã lưu. Người dùng mở chi tiết hóa đơn của thú cưng thuộc tài khoản để xem từng dòng dịch vụ và trạng thái thanh toán.

Form người dùng điền sẵn tên và số liên hệ từ hồ sơ. Khách chọn Phẫu thuật, Làm đẹp hoặc Dịch vụ khác, rồi nhập giống và tình trạng thú cưng. Phẫu thuật chỉ hiện bác sĩ Ngoại khoa. Sau khi đăng ký, đối chiếu thông tin trong lịch của người dùng và trang lịch hẹn của shop. Các lịch đã tạo trước bản cập nhật vẫn hiển thị bình thường.

Để thử gián đoạn local, dừng riêng service visits bằng `docker compose stop visits`, đặt `EXPECT_VISITS_AVAILABLE=false` khi chạy smoke rồi khởi động visits bằng `docker compose start visits`. Khi dùng CLI, thêm cùng `-f` và `--env-file` như khi khởi chạy. Khi breaker đã mở thì chờ khoảng 15 giây trước khi kiểm tra phục hồi. Dùng cùng URL web để kiểm tra hồ sơ công khai từ mã QR sau khi luồng liên cloud phục hồi. Ghi thời điểm và kết quả vào `docs/evidence/`.
