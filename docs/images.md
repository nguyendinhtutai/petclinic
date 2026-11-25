# Image container

Mỗi Dockerfile build JAR bằng Maven/Temurin 17 và chạy trên eclipse-temurin:17-jre với UID/GID 10001. Sau khi chọn registry, đăng nhập bằng CLI của cloud và dùng một tag phiên bản cố định cho cả đợt triển khai.

| Registry | Services |
| --- | --- |
| AWS ECR | gateway, customers, billing |
| GCP Artifact Registry | visits, vets, appointments |

Ví dụ từ Git Bash tại root, sau khi đặt `AWS_ACCOUNT_ID`, `AWS_REGION`, `GCP_PROJECT`, `GCP_REGION` và tạo các repository ECR cùng repository Artifact Registry `petclinic`.

```bash
AWS_REGISTRY="$AWS_ACCOUNT_ID.dkr.ecr.$AWS_REGION.amazonaws.com"
GCP_REGISTRY="$GCP_REGION-docker.pkg.dev"
aws ecr get-login-password --region "$AWS_REGION" | docker login --username AWS --password-stdin "$AWS_REGISTRY"
gcloud auth configure-docker "$GCP_REGISTRY"
for service in gateway customers billing; do
  image="$AWS_REGISTRY/petclinic/$service:v1"
  docker build -t "$image" "services/$service" && docker push "$image" || exit 1
done
for service in visits vets appointments; do
  image="$GCP_REGISTRY/$GCP_PROJECT/petclinic/$service:v1"
  docker build -t "$image" "services/$service" && docker push "$image" || exit 1
done
```

Dùng `--platform linux/amd64` nếu máy build và node khác kiến trúc. Sau khi push, điền đúng registry và tag vào các Deployment.
