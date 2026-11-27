# PetClinic trên namespace riêng

Bản thử nghiệm sử dụng commit `99ad0c5` trong namespace `petclinic-preview` của cả hai cụm. Điểm vào dùng để kiểm thử liên cloud là Gateway trên AWS EKS. Gateway và Billing gọi các API bác sĩ, lượt khám và lịch hẹn trên GCP GKE. Visits và Appointments trên GKE gọi lại Customers trên EKS để xác minh thú cưng. PostgreSQL của mỗi cụm chứa dữ liệu mẫu riêng và được khởi tạo lại nếu Pod PostgreSQL bị thay thế.

Gateway dùng ClusterIP. Để mở bản thử nghiệm liên cloud trên máy có quyền truy cập cụm, giữ lệnh chuyển tiếp cổng AWS đang chạy trong PowerShell.

**AWS EKS**

```powershell
kubectl --kubeconfig "$env:TEMP/petclinic-aws-sydney.kubeconfig" --context petclinic-aws-sydney -n petclinic-preview port-forward --address 127.0.0.1 svc/gateway 18092:8080
```

Mở [localhost:18092](http://localhost:18092/).

**Gateway trên GCP để kiểm tra riêng**

```powershell
kubectl --kubeconfig "$env:TEMP/petclinic-gcp-singapore.kubeconfig" --context gke_petclinic-multicloud_asia-southeast1_petclinic-gke -n petclinic-preview port-forward --address 127.0.0.1 svc/gateway 18093:8080
```

Mở [localhost:18093](http://localhost:18093/).

Dùng tài khoản mẫu `nhanvien` hoặc `khachhang` với mật khẩu local ghi trong [README](../../README.md). Đăng nhập Google và gửi email dùng cấu hình mặc định của bản thử nghiệm nên các luồng này chưa được bật. QR hồ sơ dùng URL HTTPS và cần một điểm truy cập HTTPS riêng để thử quét trong trình duyệt.

## Tuyến HTTPS và xác thực

- **AWS → GCP** đi qua Cloud Run và bridge GKE hiện có. Các tuyến trong [gcp-edge-routes.conf](gcp-edge-routes.conf) chuyển tiếp ba API preview. [NetworkPolicy](gcp-edge-policy.yaml) cho phép bridge kết nối tới đúng ba dịch vụ đó.
- **GCP → AWS** đi qua CloudFront và ALB hiện có. [Quy tắc ALB](aws-edge.yaml) chỉ chuyển tiếp GET tra cứu thú cưng theo ID đến [Service Customers preview](aws-customers.yaml) khi header có đúng định dạng. Customers so khớp giá trị khóa. Tuyến preview thiếu header trả 403, khóa sai với đúng định dạng trả 401. Các tuyến GCP thiếu khóa hoặc khóa sai trả 401.
- Hai cụm dùng cùng giá trị `API_KEY` trong Secret `petclinic-preview/preview-secrets`. Khóa và mật khẩu PostgreSQL chỉ lưu trong Secret. Mật khẩu PostgreSQL giữ riêng theo từng cụm.

Đã kiểm tra qua Gateway AWS với 7/7 smoke test. Tạo một thú cưng mẫu mới trên AWS, ghi lượt khám trên GCP và đọc lại lượt khám từ AWS. Dữ liệu vừa tạo chỉ xuất hiện trong bản thử nghiệm.

## Áp dụng lại cấu hình

Chạy các lệnh sau tại thư mục gốc repo. Cần AWS CLI hoặc Google Cloud CLI đã đăng nhập, `kubectl`, kubeconfig đúng cụm và quyền truy cập registry. Thay đường dẫn kubeconfig nếu máy bạn lưu ở chỗ khác. Script dùng các image của bản này đã được đẩy lên ECR và Artifact Registry.

Lần khởi động đầu tiên trên GKE có thể mất vài phút để Spring Boot và Flyway sẵn sàng. Mở đường chuyển tiếp sau khi các Deployment báo sẵn sàng.

```powershell
./infra/preview/deploy.ps1 -Cloud aws -Kubeconfig "$env:TEMP/petclinic-aws-sydney.kubeconfig" -Context petclinic-aws-sydney
./infra/preview/deploy.ps1 -Cloud gcp -Kubeconfig "$env:TEMP/petclinic-gcp-singapore.kubeconfig" -Context gke_petclinic-multicloud_asia-southeast1_petclinic-gke
```

Script trên áp dụng cấu hình nền. Khi áp dụng lại, cần khôi phục các URL liên cloud của bản thử nghiệm. Trên AWS, đặt `VETS_URL`, `VISITS_URL`, `APPOINTMENTS_URL` của Gateway và `VISITS_URL` của Billing thành `https://petclinic-api-edge-uo6houcirq-as.a.run.app/api/vets/preview-cloud`. Trên GCP, đặt `CUSTOMERS_URL` của Visits và Appointments thành `https://dzt96yve7nhex.cloudfront.net/preview-cloud`. Sau khi đồng bộ khóa preview giữa hai cụm, khởi động lại Deployment dùng khóa để môi trường nhận giá trị mới.

Bản preview `99ad0c5` đã chạy migration Customers V5 tự duyệt shop. Bản phát hành công khai thay V5 bằng thao tác giữ nguyên trạng thái duyệt. Vì vậy khi nâng cấp Customers từ bản preview cũ, Flyway sẽ báo khác checksum. Với cơ sở dữ liệu mẫu mới, V5 chạy bình thường. Nếu cần giữ dữ liệu mẫu cũ, đối chiếu các tài khoản từng được tự duyệt và xử lý lịch sử migration trước khi triển khai Customers.
