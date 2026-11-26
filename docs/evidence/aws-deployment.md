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
