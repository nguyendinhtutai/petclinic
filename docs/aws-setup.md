# AWS EKS và RDS PostgreSQL

## Xác thực và chuẩn bị

Với project tạo trong AWS Settings, mở **Projects → Additional Info** để đối chiếu tài khoản và vùng AWS. Dùng phiên CLI tạm và chọn đúng project trong trình duyệt. Thay `REGION` bằng vùng hiển thị trong AWS Settings trước khi chạy. [Vùng của AWS project](https://docs.aws.amazon.com/accounts/latest/reference/project-regions.html) · [Đăng nhập AWS CLI](https://docs.aws.amazon.com/signin/latest/userguide/command-line-sign-in.html)

```bash
aws login --profile petclinic-aws --region REGION
aws sts get-caller-identity --profile petclinic-aws --region REGION
```

Kiểm tra quyền tạo EKS, ECR, RDS và load balancer trong project vừa xác thực. Phí niêm yết của cụm EKS ở chế độ hỗ trợ tiêu chuẩn là 0,10 USD/giờ, tương đương 21,60 USD cho chín ngày trước tín dụng. Worker, database và load balancer có giá riêng. [Bảng giá EKS](https://aws.amazon.com/eks/pricing/)

Nếu nhóm có tên miền riêng, chuẩn bị quyền chỉnh DNS và xác minh tên miền cho ACM. Bản demo có thể dùng hostname mặc định của CloudFront và Cloud Run. [Xác minh tên miền cho ACM](https://docs.aws.amazon.com/acm/latest/userguide/domain-ownership-validation.html)

Chạy từ Git root để build trước ba image dành cho AWS.

```bash
docker compose --env-file tools/local/.env.example -f tools/local/docker-compose.yml build gateway customers billing
```

## Triển khai

### Hạ tầng demo CloudFormation

[Mẫu CloudFormation](../infra/aws/demo-stack.yaml) tạo VPC ở hai Availability Zone, EKS với một worker và RDS PostgreSQL 16 trong subnet riêng. Worker dùng subnet công khai để kéo image. Endpoint quản trị EKS chỉ cho phép IP của máy triển khai và các kết nối nội bộ VPC.

```bash
aws cloudformation deploy --stack-name petclinic-demo --template-file infra/aws/demo-stack.yaml \
  --profile petclinic-aws --region "$AWS_REGION" --capabilities CAPABILITY_IAM \
  --parameter-overrides ZoneA="$ZONE_A" ZoneB="$ZONE_B" OperatorCidr="$OPERATOR_IPV4/32" PostgresVersion="$POSTGRES_VERSION"
```

Chọn hai zone khác nhau trong `AWS_REGION` và bản PostgreSQL 16 có hỗ trợ ở vùng đó. RDS quản lý mật khẩu quản trị trong Secrets Manager. Chạy [SQL khởi tạo](../infra/aws/bootstrap.sql) từ VPC với tài khoản quản trị để tạo hai database và role của ứng dụng. Lấy hai mật khẩu role qua biến môi trường từ Kubernetes Secret. ConfigMap quy định tối đa bốn kết nối Hikari trên mỗi pod.

Mẫu mặc định dùng worker x86_64 `c7i-flex.large` với 4 GiB RAM. Trên Free Plan, kiểm tra loại EC2 đủ điều kiện trong vùng bằng `aws ec2 describe-instance-types --filters Name=free-tier-eligible,Values=true` và dùng tham số `WorkerInstanceType` nếu cần đổi loại máy.

### Ứng dụng và HTTPS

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

### HTTPS khi nhóm chưa có tên miền

Sau khi gateway sẵn sàng, áp dụng [Service gateway-origin](../k8s/aws/gateway-origin.yaml) và triển khai [stack CloudFront](../infra/aws/edge-stack.yaml). Cấp VPC và hai subnet riêng của stack demo, security group của EKS và ID prefix list `com.amazonaws.global.cloudfront.origin-facing` trong vùng. Dùng output `GatewayTargetGroup` để gắn target group vào Auto Scaling group của EKS bằng `aws autoscaling attach-load-balancer-target-groups`. ALB kiểm tra `/actuator/health` trước khi chuyển tiếp yêu cầu tới worker. Auto Scaling đăng ký lại worker thay thế vào cùng target group. [CloudFront VPC origins](https://docs.aws.amazon.com/AmazonCloudFront/latest/DeveloperGuide/private-content-vpc-origins.html)

Đặt `PUBLIC_DOMAIN` thành output `WebHostname`. Điền URL HTTPS của [Cloud Run](gcp-setup.md#https-khi-nhóm-chưa-có-tên-miền) vào ba URL GCP upstream, áp dụng ConfigMap và khởi động lại các Deployment AWS. Điền cùng URL CloudFront vào `CUSTOMERS_URL` trên GKE để dịch vụ GCP tra cứu thú cưng. Các địa chỉ mặc định giữ nguyên khi pod được tạo lại. Trong cấu hình một worker, website vẫn có thể gián đoạn trong lúc EKS thay worker.
