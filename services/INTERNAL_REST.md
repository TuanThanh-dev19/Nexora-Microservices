# Giao tiếp giữa các service MSS301

[NEX-017](https://github.com/TuanThanh-dev19/Nexora-Microservices/issues/17) áp dụng cho các API nội bộ phiên bản 1. Mỗi service giữ DTO, cấu hình HTTP và tài khoản database của mình. Các lớp `InternalRest` nằm trong từng project Maven để giữ khả năng build độc lập. Khi đổi chính sách HTTP, kiểm tra đồng thời Ticket, Catalog và Notification.

```mermaid
flowchart LR
    UI[React] -->|JWT| G[Spring Cloud Gateway]
    G --> T[Ticket]
    G --> C[Catalog]
    G --> N[Notification]
    G --> I[Identity]
    T -->|người dùng và vai trò| I
    C -->|người dùng và vai trò| I
    N -->|người nhận| I
    T -->|vị trí và tài sản| C
    T -->|outbox| K[Kafka]
    K --> N
```

Sơ đồ mô tả phiên E2E đã bật route service. Các route mặc định vẫn giữ monolith làm đích. Kafka dùng cho sự kiện sau commit. Quyết định cấp quyền và kiểm tra tham chiếu cần phản hồi ngay từ service sở hữu dữ liệu.

## Biên xác thực

- Gateway loại bỏ mọi header bắt đầu bằng `X-Nexora-` không phân biệt hoa thường. Gateway không định tuyến `/internal/**`. Một JWT hợp lệ vẫn nhận 404 khi gọi đường dẫn nội bộ qua Gateway.
- Các lời gọi nội bộ gửi đúng một header `X-Nexora-Service-Key`. Identity và Catalog kiểm tra khóa bằng Spring Security trước khi Spring MVC đọc và xác thực DTO. Chỉ dùng khóa ngẫu nhiên từ `INTERNAL_SERVICE_KEY` dài ít nhất 32 ký tự. Khi thiếu hoặc sai khóa, yêu cầu ẩn danh nhận 401. JWT người dùng hợp lệ nhưng thiếu khóa bị từ chối với 403. Ticket không cung cấp endpoint nội bộ.
- JWT định danh người dùng. Ticket và Catalog lấy lại trạng thái và vai trò từ Identity. Notification xác nhận người nhận đang hoạt động. Không cấp quyền dựa trên vai trò cũ khi Identity mất kết nối. Không chuyển hướng HTTP kèm khóa sang địa chỉ khác.
- Bản local dùng chung một khóa giữa các service nghiệp vụ. Cơ chế này chưa phân biệt từng service gọi. Khi triển khai Compose, giới hạn mạng nội bộ và không công khai cổng nghiệp vụ. Không gửi khóa này cho frontend hoặc đưa vào log. Nếu xoay khóa, phối hợp cập nhật cả bên gọi và bên nhận trong cửa sổ bảo trì.

## Hợp đồng REST và giới hạn

| Chủ sở hữu | Đường dẫn sau `/internal/v1` | Hành vi |
|---|---|---|
| Identity | `GET /users/{id}` | Kiểm tra ID và trạng thái. Không tìm thấy trả 404. Khi xác thực người dùng đã mất hoặc bị vô hiệu hóa, API công khai trả 401. |
| Identity | `GET /users/technicians` | Lọc theo vai trò trong SQL và lấy đủ vai trò của từng người. Ticket tạo các hồ sơ còn thiếu bằng một lệnh SQL với tham số JSON, giữ nguyên hồ sơ đã có. |
| Identity | `POST /users/resolve-batch` | 1–200 ID dương. Client loại ID trùng trước khi chia lô. |
| Catalog | `POST /references/resolve-batch` | Tối đa 200 ID dương cho mỗi loại vị trí và tài sản. Cho phép một danh sách rỗng. |
| Catalog | `POST /references/validate-ticket` | Đối chiếu ID vị trí và tài sản được yêu cầu. Trả 404 nếu thiếu tham chiếu. Ticket giữ chính sách nghiệp vụ theo danh mục. |

Kết quả tra cứu hàng loạt có thể thiếu ID không tồn tại. Client không chấp nhận bản ghi lặp hoặc nằm ngoài tập đã yêu cầu. Body rỗng, JSON lỗi hoặc sai ID trong phản hồi thành công được xử lý như lỗi phụ thuộc. Không dùng kết quả từng phần để bỏ qua xác thực.

Mỗi lần gọi có thời hạn kết nối 2 giây và đọc 3 giây. Khi nhận HTTP 502, 503 hoặc 504, client chờ 100 ms rồi thử lại tối đa một lần cho GET và `validate-ticket`. Không chủ động thử lại timeout, chuyển hướng, 4xx, lệnh batch hay thao tác ghi. Đây là giới hạn theo lần gọi, tổng thời gian của một yêu cầu có thể dài hơn khi cần nhiều lô. Khi phụ thuộc không đáp ứng, API trả 503 ProblemDetail. Các lỗi nghiệp vụ 404, 409 và 422 tiếp tục do service sở hữu nghiệp vụ xử lý.

## Chạy kiểm thử trên máy đã cấu hình

Dùng [điều kiện E2E](../MICROSERVICES_MIGRATION_PLAN.md#chạy-lại-trên-powershell) và thực hiện từ thư mục gốc. Đảm bảo Docker đang chạy, có dữ liệu baseline, file môi trường Postman local và dependency frontend. Không chạy song song hai phiên E2E trên cùng cổng.

```powershell
$env:RUN_SQLSERVER_IT = 'true'
$env:RUN_MONGODB_IT = 'true'
$env:RUN_KAFKA_IT = 'true'
foreach ($module in 'backend','services/identity-service','services/catalog-service','services/ticket-service','services/notification-service','services/api-gateway') {
    Push-Location $module
    try {
        .\mvnw.cmd --batch-mode verify
        if ($LASTEXITCODE -ne 0) { throw "Build failed in $module" }
    } finally { Pop-Location }
}
npm.cmd ci --prefix tests/e2e
python -B tests/e2e/run_gateway.py --kafka --browser
```

Bài thử sử dụng khóa ngẫu nhiên riêng trong các tiến trình thử. Sau luồng Postman và Chrome, script dừng Catalog, kiểm tra lỗi Ticket và xác nhận hộp thư vẫn dùng được. Sau khi Catalog phục hồi, script dừng Identity và kiểm tra Ticket, Catalog, Notification đều trả 503 với JWT hợp lệ và 401 nếu thiếu JWT. Cuối cùng đóng Gateway và đối soát outbox theo [quy trình Notification](notification-service/CUTOVER.md). Các tiến trình thử và container tạm được dọn khi kết thúc. Lệnh trên dùng để kiểm thử, không giữ ứng dụng chạy sau khi hoàn tất.

## Khôi phục

Giai đoạn này không thêm migration database. Trước khi thay phiên bản, lưu cấu hình cục bộ an toàn, tạo bản sao SQL và MongoDB theo [hướng dẫn sao lưu](notification-service/CUTOVER.md) và lưu các JAR đang chạy. Nếu có lỗi phân quyền, dữ liệu hoặc sự cố 503 kéo dài, đóng ghi và dừng tiến trình mới. Không tắt kiểm tra khóa hay bỏ qua Identity để mở lại dịch vụ.

Dùng phiên bản trước NEX-017 tại `9a85772` trong một thư mục riêng nếu cần build lại. Giữ nguyên schema Ticket V9. Khôi phục bộ JAR, biến môi trường và route đã lưu, khởi động Identity, Catalog, Ticket, Notification rồi Gateway. Kiểm tra health, đăng nhập, quyền và dữ liệu trước khi mở ghi. Nếu đã phát sinh thay đổi, đối chiếu hồ sơ kỹ thuật viên, các ticket, outbox và MongoDB với bản chụp trước khi quyết định xử lý. Không phục hồi đè lên dữ liệu mới.
