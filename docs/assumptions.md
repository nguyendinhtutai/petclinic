# Giả định và quyết định

- Git checkout nằm trong thư mục petclinic con. Bản checkout ban đầu chỉ có README và .gitignore. Ba tài liệu hợp đồng, quy ước và dữ liệu mẫu chưa có nên được tạo lần đầu từ yêu cầu đính kèm.
- JSON và endpoint chưa được mô tả cụ thể được chốt trong hợp đồng mới. Lỗi ngoài dự kiến trả INTERNAL_ERROR. Xóa chủ nuôi còn thú cưng trả VALIDATION_ERROR. Lịch chuyển trạng thái một chiều để lịch đã hủy không được kích hoạt lại.
- Dữ liệu mẫu là hư cấu. Lịch sử demo chỉ dùng nội dung giả. API công khai bỏ mọi thông tin chủ nuôi và loại id nội bộ khỏi lịch sử truyền ra ngoài.
- UI nội bộ cần nhập API key và giữ trong bộ nhớ của tab. Trang QR công khai sử dụng HTTPS. Compose có reverse proxy TLS tùy chọn để thử đường dẫn QR qua cổng 8443.
- Cho phép tối đa hai lần thử lại sau lần gọi đầu tiên với GET/HEAD. Mỗi mutation chỉ được gửi một lần vì backend có thể đã ghi thành công trước khi kết nối lỗi.
- Compose và hai ConfigMap đặt TZ=Asia/Ho_Chi_Minh để kiểm tra ngày sinh và ngày khám theo ngày của phòng khám.
