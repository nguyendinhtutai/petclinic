# Triển khai phần GCP tại Singapore

Ngày 26/11/2026, giờ UTC+07. Project `petclinic-multicloud`, vùng `asia-southeast1`. Image được build từ commit `a58dadbbc357`.

| Tài nguyên | Kết quả |
| --- | --- |
| GKE `petclinic-gke` | Autopilot ở trạng thái RUNNING. Control plane dùng endpoint DNS và xác thực IAM |
| Cloud SQL `petclinic-postgres` | PostgreSQL 16 Enterprise, `db-f1-micro`, 10 GiB SSD, IP riêng và TLS bắt buộc |
| Artifact Registry `petclinic` | Có ba image `vets`, `visits` và `appointments` với tag `a58dadbbc357` |
| Namespace `petclinic` | Ba Deployment ghim image theo digest, mỗi Deployment sẵn sàng 1/1 replica |
| Database | `vets`, `visits` và `appointments` có role riêng. Database appointments đã cài `btree_gist` |

Tài khoản node GKE có quyền đọc Artifact Registry ở cấp repository. Khóa API và mật khẩu ứng dụng nằm trong Kubernetes Secret. Job PostgreSQL đã hoàn thành và Secret bootstrap đã được xóa.

## Kiểm thử

Smoke test qua port-forward của Kubernetes đạt 7/7 mục.

| Phép thử | Kết quả |
| --- | --- |
| `/actuator/health` trên từng service | Cả ba trả `UP` |
| `GET /api/vets` thiếu khóa | HTTP 401 |
| `GET /api/vets` với khóa | 4 bác sĩ mẫu từ Cloud SQL |
| `GET /api/visits?petId=1` | Đọc được lịch sử khám mẫu |
| `GET /api/appointments/available` | Trả 18 khung giờ trống cho ngày thử |

Để kiểm tra Deployment trong project này bằng tài khoản đã có quyền IAM, chạy:

```bash
gcloud container clusters get-credentials petclinic-gke --region=asia-southeast1 --project=petclinic-multicloud --dns-endpoint
kubectl --context gke_petclinic-multicloud_asia-southeast1_petclinic-gke -n petclinic get deployments
```

Ba service dùng `ClusterIP`. Luồng tạo lượt khám và đặt lịch cần endpoint `customers` trên AWS và cùng khóa API giữa hai cụm. [Hướng dẫn cấu hình GCP](../gcp-setup.md)

## HTTPS bằng hostname mặc định

Deployment `petclinic-api-bridge` đã rollout trên GKE. Cloud Run `petclinic-api-edge` dùng Direct VPC egress để truy cập load balancer nội bộ của bridge. URL HTTPS `https://petclinic-api-edge-uo6houcirq-as.a.run.app` trả trạng thái `UP` cho health check. Ba tuyến bác sĩ, lượt khám và khung giờ đặt lịch đều trả HTTP 401 khi thiếu khóa API. Yêu cầu `GET /api/vets` với khóa hợp lệ đọc được danh sách bác sĩ mẫu từ Cloud SQL qua Cloud Run.

Ngày 27/11/2026, Deployment `appointments` đã rollout image từ commit `4455c04f5fd6`. Flyway xác nhận migration V2 trên Cloud SQL. Phiên bản này thêm lọc theo ngày, bác sĩ, trạng thái và chuyển lịch sang `CONFIRMED`. Hai ràng buộc chặn trùng lịch trong PostgreSQL vẫn áp dụng với lịch đã xác nhận.

Đợt cập nhật thông tin đặt lịch dùng image từ `8ce8f8258169`. GKE đã hoàn tất rollout và Flyway xác nhận migration V3 trên Cloud SQL. Các trường mới gồm tên chủ nuôi, số liên hệ, giống vật nuôi, dịch vụ và tình trạng. Các lịch cũ tiếp tục đọc được.
