# Triển khai phần AWS tại Sydney

Ngày 26/11/2026, giờ UTC+07. Vùng AWS `ap-southeast-2`. Image dịch vụ được build từ commit `a58dadbbc357`.

## ECR

Ba image Linux amd64 đã được tải lên ECR với tag `a58dadbbc357`. Các repository dùng tag bất biến. ECR trả digest sau cho từng image.

| Repository | Digest |
| --- | --- |
| `petclinic/gateway` | `sha256:ebb4dac6f91453609c6d77af6c7d4b3176f1cff293bfc70c747192c03cede6c7` |
| `petclinic/customers` | `sha256:ef50ce89e05e2eff851d5feda839a4b37c385ed80c38d41806d455318bb4d7f6` |
| `petclinic/billing` | `sha256:9c0b6aa4a7dc266b73e29befe9ed28a7da89986fd4a50a4290aa7d326b0f56b9` |

## EKS tại Sydney

Stack `petclinic-demo-sydney` tạo cụm `petclinic-eks` phiên bản Kubernetes 1.37 ở chế độ hỗ trợ tiêu chuẩn. `kubectl get nodes` xác nhận worker `c7i-flex.large` ở trạng thái `Ready`. CoreDNS có đủ hai replica sẵn sàng.

Lượt tạo đầu tiên với `t3.medium` bị AWS Free Plan từ chối ở bước khởi chạy EC2. Stack cũ đã rollback và giữ một snapshot RDS theo chính sách `Snapshot`. Lượt tạo mới dùng `c7i-flex.large` x86_64 với 4 GiB RAM. EC2 xác nhận loại máy này đủ điều kiện Free Tier ở Sydney trước khi triển khai.

## RDS và ứng dụng AWS

Stack `petclinic-demo-sydney` ở trạng thái `CREATE_COMPLETE`. RDS PostgreSQL 16.13 chạy trên `db.t4g.micro` trong subnet riêng với mã hóa lưu trữ. Job khởi tạo đã tạo hai database `customers` và `billing` với role riêng. Secret tạm phục vụ khởi tạo đã được xóa.

Các Deployment `customers`, `billing` và `gateway` ghim image theo digest từ ECR và sẵn sàng 1/1 replica. ALB nội bộ báo target healthy ở `/actuator/health`.

Smoke qua port-forward của EKS đạt 7/7 mục.

| Phép thử | Kết quả |
| --- | --- |
| Gateway health | `UP` |
| Frontend | HTTP 200 |
| API thiếu khóa | HTTP 401 |
| Customers và RDS | Đọc được 4 chủ nuôi mẫu |
| Billing và RDS | Đọc được 6 bảng giá mẫu |
| QR | HTTP 200 và `image/png` |
| Chi tiết khi visits chưa kết nối | Hồ sơ nội bộ và công khai cùng trả HTTP 200, `visitsAvailable=false` và danh sách lượt khám rỗng |

## Website HTTPS

Stack `petclinic-edge` ở trạng thái `CREATE_COMPLETE`. CloudFront phục vụ [website PetClinic](https://dzt96yve7nhex.cloudfront.net/) qua VPC origin và ALB nội bộ. Auto Scaling đăng ký worker vào target group của ALB. ALB kiểm tra sức khỏe gateway trước khi định tuyến.

Qua URL công khai, trang chính và trang `/pet.html?code=PET-000001` trả HTTP 200. `/actuator/health` trả `UP`. Tuyến `/api/owners` trả HTTP 401 khi thiếu khóa API.

## Kiểm thử hai chiều

Gateway và billing gọi API GCP qua Cloud Run. Visits và appointments gọi customers AWS qua CloudFront. Hai cụm đã nạp cùng khóa API từ Secret của từng cụm. PostgreSQL ở cả hai cloud tiếp tục dùng địa chỉ riêng.

`tests/smoke-test.sh` chạy trên URL CloudFront đạt 7/7 mục.

| Phép thử | Kết quả |
| --- | --- |
| Health và frontend | Gateway `UP`, trang chính và trang QR tải được |
| Xác thực và tìm chủ nuôi | HTTP 401 cho khóa sai hoặc thiếu. Tìm được chủ nuôi theo tên tiếng Việt |
| Bác sĩ | Đọc dữ liệu GCP từ gateway AWS |
| QR | Tải PNG và chuyển hướng đến trang hồ sơ. Giải mã PNG riêng bằng ZXing xác nhận URL HTTPS CloudFront |
| Chi tiết thú cưng | Hồ sơ nội bộ và công khai đều có lịch sử khám từ GCP. Hồ sơ công khai chỉ hiển thị dữ liệu được phép |
| Đặt lịch | Tạo lịch HTTP 201, chặn đặt trùng HTTP 409 rồi hủy lịch thử |
| Lượt khám và hóa đơn | Tạo lượt khám qua GCP, lập hóa đơn qua AWS, tải PDF và chặn hóa đơn trùng |

Bản demo dùng một worker EKS và RDS một zone. CloudFront giữ cùng địa chỉ HTTPS trong lúc ứng dụng được cập nhật. Mất worker duy nhất vẫn có thể làm website gián đoạn đến khi worker thay thế và gateway sẵn sàng.
