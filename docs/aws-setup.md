# AWS EKS và RDS PostgreSQL

1. Dùng EKS với IP pod từ VPC và AWS Load Balancer Controller có IAM phù hợp. Chuẩn bị subnet công khai ở ít nhất hai Availability Zone cho ALB và node có quyền pull ECR. Các manifest dùng IngressClass `alb`. [AWS Load Balancer Controller](https://docs.aws.amazon.com/eks/latest/userguide/aws-load-balancer-controller.html)
2. Tạo RDS PostgreSQL 16 ở subnet riêng. Cho phép TCP 5432 từ security group của các node hoặc pod EKS, theo mô hình mạng đã chọn. Tạo database `customers` và `billing`, mỗi database do một tài khoản của service sở hữu với quyền tạo bảng và sequence cho Flyway. Điền DNS thực của RDS vào ConfigMap. [TLS trên RDS PostgreSQL](https://docs.aws.amazon.com/AmazonRDS/latest/UserGuide/PostgreSQL.Concepts.General.SSL.html)
3. Chuẩn bị ACM certificate bao phủ domain frontend và domain customers. Điền ARN vào Ingress. Đặt `PUBLIC_DOMAIN` thành hostname frontend và điền domain GCP vào ba URL upstream tương ứng trong ConfigMap. [ALB Ingress](https://docs.aws.amazon.com/eks/latest/userguide/alb-ingress.html)
4. Push image theo [hướng dẫn registry](images.md). Tạo `k8s/aws/secret.yaml` từ mẫu trong môi trường cục bộ đã bảo vệ và điền khóa API dùng chung với GCP cùng thông tin hai tài khoản DB. Mẫu dùng `DB_SSLMODE=require` trên mạng riêng. Có thể bật `verify-full` bằng cách mount CA RDS vào đường dẫn `.postgresql/root.crt` dưới Java user.home và dùng đúng hostname RDS.
5. Đặt biến `AWS_CONTEXT` rồi áp dụng đúng ngữ cảnh và chờ rollout.

```bash
kubectl --context "$AWS_CONTEXT" apply -f k8s/aws/namespace.yaml
kubectl --context "$AWS_CONTEXT" apply -f k8s/aws/configmap.yaml -f k8s/aws/secret.yaml
for service in customers billing gateway; do
  kubectl --context "$AWS_CONTEXT" apply -f "k8s/aws/$service.yaml"
  kubectl --context "$AWS_CONTEXT" -n petclinic rollout status "deployment/$service" --timeout=180s
done
kubectl --context "$AWS_CONTEXT" apply -f k8s/aws/ingress.yaml
kubectl --context "$AWS_CONTEXT" -n petclinic get ingress
```

Trỏ hai hostname về ALB. Host customers mở tuyến HTTPS tra cứu theo id dành cho GCP. API vẫn yêu cầu khóa. RDS và billing ở mạng riêng. Chạy [bài kiểm tra kết nối](connectivity-test.md) sau khi cả hai cloud sẵn sàng.
