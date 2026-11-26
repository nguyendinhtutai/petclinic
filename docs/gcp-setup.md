# GCP GKE và Cloud SQL PostgreSQL

1. Dùng GKE có VPC-native networking, HTTP load balancing và quyền tải image từ Artifact Registry. Nếu node riêng, cấu hình Cloud NAT hoặc tuyến egress tới HTTPS của AWS. [GKE Ingress](https://docs.cloud.google.com/kubernetes-engine/docs/concepts/ingress)
2. Tạo Cloud SQL PostgreSQL 16 dùng private IP trong mạng mà GKE truy cập được. Tạo database `vets`, `visits`, `appointments` cùng tài khoản sở hữu riêng. Có thể cài `btree_gist` vào database appointments trước bằng tài khoản quản trị nếu tài khoản Flyway thiếu quyền tạo extension. [Kết nối Cloud SQL](https://docs.cloud.google.com/sql/docs/postgres/connection-options) · [Extension PostgreSQL](https://docs.cloud.google.com/sql/docs/postgres/extensions)
3. Tạo IP tĩnh global và certificate Compute Engine có sẵn, rồi chỉnh tên trong Ingress. Trỏ DNS của hostname GCP đến IP và điền hostname đó vào rule. Đặt IP private của Cloud SQL và URL HTTPS của customers bên AWS trong ConfigMap. Service GKE dùng NEG và BackendConfig với health check cổng ứng dụng. [Cấu hình GKE Ingress](https://docs.cloud.google.com/kubernetes-engine/docs/how-to/ingress-configuration)
4. Push image theo [hướng dẫn registry](images.md). Tạo `k8s/gcp/secret.yaml` từ mẫu và điền cùng API key với EKS và thông tin tài khoản DB. Đặt biến `GCP_CONTEXT` rồi áp dụng các manifest.

```bash
kubectl --context "$GCP_CONTEXT" apply -f k8s/gcp/namespace.yaml
kubectl --context "$GCP_CONTEXT" apply -f k8s/gcp/configmap.yaml -f k8s/gcp/secret.yaml
for service in vets visits appointments; do
  kubectl --context "$GCP_CONTEXT" apply -f "k8s/gcp/$service.yaml"
  kubectl --context "$GCP_CONTEXT" -n petclinic rollout status "deployment/$service" --timeout=180s
done
kubectl --context "$GCP_CONTEXT" apply -f k8s/gcp/ingress.yaml
kubectl --context "$GCP_CONTEXT" -n petclinic describe ingress petclinic-gcp
```

Chờ Ingress nhận IP và các backend healthy. Kiểm tra DNS và certificate trước khi chạy [bài kiểm tra kết nối](connectivity-test.md).

## Kiểm tra GCP trước khi nối hai cloud

Với cluster dùng endpoint DNS và xác thực IAM, lấy cấu hình `kubectl` bằng `gcloud container clusters get-credentials CLUSTER --region=REGION --project=PROJECT --dns-endpoint`. [Truy cập GKE bằng kubectl](https://docs.cloud.google.com/kubernetes-engine/docs/how-to/cluster-access-for-kubectl)

Với Cloud SQL dung lượng nhỏ, ConfigMap đặt tối đa bốn kết nối Hikari trên mỗi pod và giữ một kết nối chờ. Dùng `ClusterIP` trong giai đoạn kiểm tra nội bộ. Chạy các lệnh sau ở hai terminal để xác minh service vets đã kết nối PostgreSQL.

```bash
kubectl --context "$GCP_CONTEXT" -n petclinic port-forward service/vets 18083:8083
```

```bash
curl --fail http://127.0.0.1:18083/actuator/health
```

Các yêu cầu tạo lượt khám và đặt lịch cần `CUSTOMERS_URL` trỏ tới endpoint AWS thật. Dùng cùng giá trị `API_KEY` trong hai cluster để bật luồng đó. Áp dụng Ingress khi đã có hostname và chứng chỉ TLS.

[Kết quả triển khai tại Singapore](evidence/gcp-deployment.md)

## HTTPS khi nhóm chưa có tên miền

Build [image bridge](../infra/gcp/bridge/Dockerfile) và push lên Artifact Registry. Điền image vào [manifest bridge](../k8s/gcp/api-bridge.yaml), điều chỉnh `loadBalancerSourceRanges` theo subnet VPC của Cloud Run rồi áp dụng vào GKE. Lấy IP của Service `petclinic-api-bridge` sau khi load balancer nội bộ sẵn sàng. [Load balancer nội bộ trên GKE](https://cloud.google.com/kubernetes-engine/docs/how-to/internal-load-balancing)

Triển khai cùng image trên Cloud Run, dùng Direct VPC egress chế độ `private-ranges-only` tới subnet GKE. Đặt `VETS_UPSTREAM`, `VISITS_UPSTREAM` và `APPOINTMENTS_UPSTREAM` thành địa chỉ `IP:8080` của load balancer nội bộ. Cho phép gọi dịch vụ Cloud Run bằng HTTPS. Các API dữ liệu vẫn kiểm tra `X-API-Key` tại GKE. Điền hostname CloudFront vào `CUSTOMERS_URL` và khởi động lại `visits` và `appointments` để cập nhật cấu hình. [Direct VPC egress](https://cloud.google.com/run/docs/configuring/vpc-direct-vpc)
