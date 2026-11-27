# Hợp đồng API PetClinic

## 1. Chung

Mọi đường dẫn dưới /api yêu cầu X-API-Key, ngoại trừ gateway /api/public/**. Request/response dùng JSON trừ QR và PDF. Tạo trả 201, xóa trả 204. Id là số nguyên dương. Lỗi gồm error và message tiếng Việt.

| HTTP | error |
| --- | --- |
| 400 | VALIDATION_ERROR |
| 401 | UNAUTHORIZED |
| 404 | NOT_FOUND |
| 409 | SLOT_CONFLICT / INVOICE_EXISTS |
| 500 | INTERNAL_ERROR |
| 503 | UPSTREAM_UNAVAILABLE |
| 504 | UPSTREAM_TIMEOUT |

## 2. Gateway

/owners và /pets → customers, /vets → vets, /visits → visits, /appointments → appointments, /prices và /invoices → billing (đều bắt đầu bằng /api).

## 3. Customers

- GET /api/owners?q=... tìm tên hoặc số điện thoại. GET /api/owners/{id} đọc một chủ. POST /api/owners, PUT /api/owners/{id}, DELETE /api/owners/{id}. JSON chủ nuôi có id, name, phone, address. Chủ còn thú cưng không thể xóa.
- GET /api/pets?ownerId=... lọc tùy chọn. POST /api/pets, PUT và DELETE /api/pets/{id}. JSON thú cưng có id, petCode, name, birthDate, typeId, ownerId và breed. Request ghi bỏ id và petCode. Breed có thể để trống. Mã do hệ thống cấp và giữ nguyên.
- GET /api/pets/id/{id}, GET /api/pets/code/{code}, GET /api/pets/{code}/qr (image/png).
- GET /api/pets/types trả danh sách {id, name}.

## 4. Vets

GET /api/vets và GET /api/vets/{id}. JSON {id, name, specialties} với specialties là mảng chuỗi.

## 5. Visits

GET /api/visits?petId=..., GET /api/visits/{id}, POST /api/visits. JSON {id, petId, visitDate, description}. POST bỏ id.

## 6. Appointments

- GET /api/appointments/available?vetId=...&date=YYYY-MM-DD&petId=... (petId tùy chọn). Trả mảng {startTime, endTime, available} gồm tất cả 18 khung.
- GET /api/appointments hỗ trợ bộ lọc petId và vetId. POST /api/appointments nhận {petId, vetId, startTime}; trả {id, petId, vetId, startTime, endTime, status}.
- PATCH /api/appointments/{id} nhận {status}. BOOKED có thể chuyển sang COMPLETED hoặc CANCELLED. Cho phép gửi lại trạng thái hiện tại.
- Khung 30 phút, UTC+07:00, đầu ca 08:00 và cuối ca 17:00. Chỉ lịch CANCELLED được loại khỏi ràng buộc trùng.

## 7. Billing

- GET /api/prices trả {id, name, unitPrice}.
- POST /api/invoices nhận {visitId, items:[{priceId, quantity}]}. GET /api/invoices/{id} đọc hóa đơn. JSON gồm id, visitId, ownerName, petName, createdAt, total, items. Mỗi item gồm priceId, name, quantity, unitPrice, lineTotal.
- GET /api/invoices/{id}/pdf trả application/pdf.

## 8. Chi tiết thú cưng

GET /api/pet-details/{petCode} trả {pet, owner, visits, visitsAvailable}. GET /api/public/pets/{petCode} trả {pet, ownerName, species, visits, visitsAvailable}. Pet công khai gồm petCode, name, birthDate, typeId và breed. OwnerName là tên gọi của chủ nuôi. Nếu visits lỗi, cả hai trả 200 với visits=[] và visitsAvailable=false. /pet/{petCode} chuyển đến /pet.html?code={petCode}.

GET /api/customer/pets/{petCode}/invoices/{id}/payment-qr trả ảnh PNG cho người dùng đã đăng nhập khi hóa đơn thuộc thú cưng của phiên và đang chờ thanh toán. Hóa đơn đã thanh toán hoặc mã QR chưa được cấu hình trả 404.
