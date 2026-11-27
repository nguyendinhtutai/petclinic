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

## Đăng nhập nhân viên và giao diện mới

Image gateway build từ commit `f88c1954b22d` đã rollout trên EKS với digest `sha256:0279141a6fd534abc3b1374f9646b5d8b7465183ef618e641e49e28221497311`. Tài khoản demo lưu tên đăng nhập và hash có salt trong Secret riêng của gateway.

- Maven gateway đạt 6/6. Smoke Docker Compose đạt 7/7 qua API.
- Chrome desktop và điện thoại tải được ảnh, đăng nhập, giữ phiên sau khi tải lại và đăng xuất. Kiểm tra local tạo được hồ sơ chủ nuôi từ giao diện sau khi đăng nhập.
- Trên URL CloudFront, đăng nhập trả cookie `Secure`, `HttpOnly` và `SameSite=Strict`. Phiên đọc được dữ liệu chủ nuôi trên AWS và bác sĩ trên GCP. Gateway chặn đăng xuất thiếu CSRF token, hủy phiên khi đăng xuất hợp lệ và giữ trang QR công khai.

Ảnh phòng khám được tạo bằng ImageGen. [Tệp ảnh trong gateway](../../services/gateway/src/main/resources/static/clinic-pets.jpg)

> Photorealistic editorial website photograph for a modern veterinary clinic dashboard and staff login. A friendly golden retriever beside a gray tabby cat, both sitting naturally together on a low cream examination bench, centered slightly to the right. Soft sunny daylight from a clinic window, warm ivory walls and muted sage cabinets softly blurred, quiet calm mood. Natural fur, eye-level framing, premium photographic color with gentle green accents. Landscape 3:2 composition with the animals occupying the central two-thirds and with generous margins so the image can be cropped to a square. No people, no logos, no text, no watermark.

## Trang chủ và đăng ký hai loại tài khoản

Customers và gateway từ commit `5b41fbc317c6` đã rollout trên EKS. Flyway đã áp dụng migration V3 để lưu tài khoản trên RDS riêng.

- Gateway và customers đạt 11/11 bài kiểm thử Maven. Smoke Docker Compose đạt 7/7.
- Chrome local xác nhận đăng ký người dùng, chặn tên trùng, giới hạn hồ sơ theo tài khoản, đăng ký shop, duyệt từ tài khoản quản trị và đăng nhập lại để nhận quyền. Trang chủ và biểu mẫu dùng được trên điện thoại.
- CloudFront trả trang chủ, ảnh và hai lối đăng nhập. Gateway từ chối đăng ký thiếu thông tin, từ chối đăng nhập sai và chặn truy cập hồ sơ riêng khi chưa đăng nhập. Hồ sơ QR vẫn đọc được lịch sử khám từ GCP. Kiểm thử online dùng yêu cầu không tạo dữ liệu.

## Luồng quản lý mở rộng ngày 27/11/2026

Gateway và Billing từ commit `d5e7f80f2f07` đã rollout trên EKS. Flyway xác nhận Billing áp dụng migration V3 để ghi ID thú cưng cho hóa đơn mới. GKE đã cập nhật Appointments cùng đợt.

CloudFront trả trang chủ mới và API hồ sơ QR. API trả lịch sử khám từ GCP, đồng thời loại thông tin chủ nuôi. Luồng có xác thực, thay đổi dữ liệu và tình huống GCP gián đoạn được kiểm thử trên Docker Compose. [Kết quả local](local-verification.md)

Gateway từ commit `57a794144a59` đã rollout phần tự thêm thú cưng, đặt và hủy lịch. Chrome trên Docker Compose xác nhận tài khoản mới tự thêm thú cưng, đặt lịch, hủy lịch đã được shop xác nhận và bị chặn khi hủy lịch của thú cưng khác. Test Gateway đạt 9/9, smoke Compose đạt 7/7. CloudFront phục vụ giao diện mới, yêu cầu đăng nhập cho thao tác ghi và vẫn mở được hồ sơ QR.

Gateway từ commit `ec7926522ec5` đã rollout form đặt lịch mở rộng. CloudFront phục vụ form và hotline `0376946462`. Hồ sơ QR mẫu tiếp tục đọc được lịch sử khám từ GCP. Chrome trên Docker Compose kiểm thử cả ba dịch vụ, điền sẵn thông tin liên hệ, đặt và hủy lịch, và hiển thị thông tin đã lưu trong khu vực shop. Appointments và Gateway đạt 12/12 test Maven. Smoke Compose đạt 7/7.

## Nhận diện PetClinic

Gateway từ commit `56e79af9fb36` đã rollout trên EKS. CloudFront trả logo trùng với tệp trong bản release, cả trang chủ lẫn trang QR đều dùng tệp này. Chrome trên Docker Compose xác nhận logo và giao diện ở trang chủ, hộp đăng nhập, tài khoản người dùng, shop và trang QR tại 390 px và 1440 px.

Logo nền trong suốt được tách từ ảnh mẫu bằng công cụ ImageGen tích hợp. [Tệp logo](../../services/gateway/src/main/resources/static/petclinic-logo.png)

> Edit target: the PetClinic veterinary logo in the user's latest attached image. Extract only the illustrated emblem on the left of the image, keeping its familiar proportions and elements: the dark forest green dog in profile, ivory and golden yellow cat, veterinary cross, small yellow heart, and integrated PC lettering. Remove the large PetClinic wordmark and Vietnamese subtitle to the right, the entire rectangular cream backdrop and dark screenshot border. Preserve the ivory design details inside the emblem. Center the isolated mark on a tightly framed square transparent canvas with a small, balanced margin. Clean flat color, crisp edges suitable for a website header and favicon. No added text, shadows or extra shapes.
