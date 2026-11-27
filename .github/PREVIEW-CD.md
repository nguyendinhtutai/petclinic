# CI/CD cho PetClinic preview

Workflow [PetClinic CI and preview](workflows/preview.yml) chạy Maven verify cho các service bị ảnh hưởng. Khi bật CD, workflow trên `main` so sánh với lần deploy preview thành công gần nhất để thu hồi các thay đổi từ lần deploy lỗi hoặc bị bỏ lỡ. Lần đầu bật hoặc chạy thủ công từ `main` sẽ kiểm tra cả sáu service. Các lượt deploy được xếp hàng.

Build tạo image Linux amd64 và gắn tag theo service và commit. Nếu tag đã có trong registry, workflow dùng lại digest đó. Image AWS nằm trong ECR `petclinic/preview`. Image GCP nằm trong các đường dẫn `preview-*` của Artifact Registry `petclinic`. Artifact của workflow lưu commit, service, cloud và digest. Mỗi lần deploy chỉ cập nhật image của Deployment đã có trong `petclinic-preview`, vì script dựng namespace ban đầu có thể ghi lại cấu hình API liên cloud.

## Bật quyền deploy preview

Đăng ký runner Linux riêng có nhãn `petclinic-preview`, có sẵn AWS CLI, kubectl, Python 3 và Bash. Runner cần truy cập được Kubernetes API của EKS từ mạng đã được cho phép và DNS endpoint của GKE. Dùng runner dành riêng cho workflow triển khai đã được review. PR chạy trên runner do GitHub quản lý. Giữ giới hạn mạng EKS hiện có.

Tạo hai GitHub Environment `preview-build` và `preview`, chỉ cho phép nhánh `main`. Trust OIDC phải ràng buộc đúng repository, chủ sở hữu và environment tương ứng.

| Nơi đặt | Cấu hình |
| --- | --- |
| `preview-build` | `AWS_PREVIEW_PUBLISH_ROLE`, `GCP_PREVIEW_WIF_PROVIDER`, `GCP_PREVIEW_PUBLISH_ACCOUNT` |
| `preview` | `AWS_PREVIEW_DEPLOY_ROLE`, `GCP_PREVIEW_WIF_PROVIDER`, `GCP_PREVIEW_DEPLOY_ACCOUNT` |
| Secret của `preview` | `PREVIEW_API_KEY`, trùng khóa của môi trường dữ liệu mẫu |
| Repository variable | `PETCLINIC_PREVIEW_ENABLED=true` sau khi xác minh quyền và runner |

Identity build chỉ cần ghi và đọc image ở registry tương ứng. Identity deploy cần mô tả đúng cụm và Kubernetes RBAC trong `petclinic-preview` để đọc, theo dõi và cập nhật các Deployment được quản lý. Trên EKS cần thêm quyền đọc Service và Pod, cùng quyền tạo `pods/portforward` để kiểm tra qua Gateway. Các identity này không cần đọc Kubernetes Secret hoặc cập nhật tài nguyên production.

Áp dụng [các Role trong namespace preview](../infra/preview/deployer-rbac.yaml) vào hai cụm khi thiết lập danh tính. Dùng RoleBinding để gắn `petclinic-preview-deployer` cho identity deploy trên từng cụm. Chỉ gắn thêm `petclinic-preview-smoke` cho identity deploy EKS. Kiểm tra bằng `kubectl auth can-i` dưới danh tính của runner trước khi bật cờ. Preview cần cho phép cập nhật các Deployment được liệt kê và production cần từ chối thao tác này.

## Kiểm tra, rollback và phát hành production

Workflow chờ rollout từng service theo thứ tự phụ thuộc. Sau đó kiểm tra health và chạy smoke test qua Gateway AWS với dữ liệu mẫu liên cloud. Nếu rollout hoặc smoke test thất bại, nó trả lại digest trước đó của các service đã thử cập nhật và kiểm tra lại. Nếu job bị hủy hoặc mất kết nối, đối chiếu log và image đang chạy trước khi chạy lại.

Bước production sẽ được cấu hình riêng, có người duyệt và dùng digest từ lần preview thành công. Cần kiểm tra tính tương thích của migration Flyway với image trước và giữ bước duyệt đăng ký shop trước khi phát hành bản hiện tại. Rollback image chỉ thay đổi workload Kubernetes và không hoàn tác migration cơ sở dữ liệu.
