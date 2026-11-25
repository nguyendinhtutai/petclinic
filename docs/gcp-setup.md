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
