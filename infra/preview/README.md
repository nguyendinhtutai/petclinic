# PetClinic trên namespace riêng

Bản thử nghiệm sử dụng commit `99ad0c5` trên EKS và GKE. Mỗi cụm chạy đủ sáu dịch vụ và PostgreSQL với dữ liệu mẫu trong namespace `petclinic-preview`. Hai bản thử nghiệm có cơ sở dữ liệu riêng và chạy độc lập. Dữ liệu mẫu được tạo lại nếu Pod PostgreSQL bị thay thế.

Các Service dùng ClusterIP. Để mở trình duyệt trên máy có quyền truy cập cụm, giữ lệnh chuyển tiếp cổng đang chạy trong PowerShell.

**AWS EKS**

```powershell
kubectl --kubeconfig "$env:TEMP/petclinic-aws-sydney.kubeconfig" --context petclinic-aws-sydney -n petclinic-preview port-forward --address 127.0.0.1 svc/gateway 18092:8080
```

Mở [localhost:18092](http://localhost:18092/).

**GCP GKE**

```powershell
kubectl --kubeconfig "$env:TEMP/petclinic-gcp-singapore.kubeconfig" --context gke_petclinic-multicloud_asia-southeast1_petclinic-gke -n petclinic-preview port-forward --address 127.0.0.1 svc/gateway 18093:8080
```

Mở [localhost:18093](http://localhost:18093/).

Dùng tài khoản mẫu `nhanvien` hoặc `khachhang` với mật khẩu local ghi trong [README](../../README.md). Đăng nhập Google và gửi email dùng cấu hình mặc định của bản thử nghiệm nên các luồng này chưa được bật. QR hồ sơ dùng URL HTTPS và cần một điểm truy cập HTTPS riêng để thử quét trong trình duyệt.

## Áp dụng lại cấu hình

Chạy các lệnh sau tại thư mục gốc repo. Cần AWS CLI hoặc Google Cloud CLI đã đăng nhập, `kubectl`, kubeconfig đúng cụm và quyền truy cập registry. Thay đường dẫn kubeconfig nếu máy bạn lưu ở chỗ khác. Script dùng các image của bản này đã được đẩy lên ECR và Artifact Registry.

Lần khởi động đầu tiên trên GKE có thể mất vài phút để Spring Boot và Flyway sẵn sàng. Mở đường chuyển tiếp sau khi các Deployment báo sẵn sàng.

```powershell
./infra/preview/deploy.ps1 -Cloud aws -Kubeconfig "$env:TEMP/petclinic-aws-sydney.kubeconfig" -Context petclinic-aws-sydney
./infra/preview/deploy.ps1 -Cloud gcp -Kubeconfig "$env:TEMP/petclinic-gcp-singapore.kubeconfig" -Context gke_petclinic-multicloud_asia-southeast1_petclinic-gke
```
