# Notification Service

Service Spring Boot độc lập cho hộp thông báo của người dùng Nexora. [NEX-012](https://github.com/TuanThanh-dev19/Nexora-Microservices/issues/12) triển khai ba API hiện có và MongoDB riêng ở giai đoạn 7. [NEX-013](https://github.com/TuanThanh-dev19/Nexora-Microservices/issues/13) chuyển bản chụp lịch sử local. [NEX-014](https://github.com/TuanThanh-dev19/Nexora-Microservices/issues/14) bổ sung consumer Kafka có thể bật theo môi trường. Gateway mặc định vẫn chuyển yêu cầu về monolith.

Xem [quy trình đối soát và diễn tập chuyển Gateway](CUTOVER.md) để kiểm tra backup, thay đổi trạng thái đã đọc và rollback trên bản sao cô lập trước khi đổi route thật.

## Kiến trúc và phạm vi dữ liệu

```mermaid
flowchart LR
    UI[React SPA] -->|Bearer JWT| GW[Spring Cloud Gateway 8080]
    GW -->|GET hoặc PATCH| NS[Notification Service 8086]
    NS -->|REST nội bộ| IS[Identity Service 8083]
    NS -->|MongoDB| DB[(nexora_notification)]
    T[Ticket Service] -->|Cùng transaction| O[(Ticket SQL và outbox)]
    O --> P[Publisher trong Ticket Service]
    P -->|Khóa theo ticketId| K[Kafka]
    K -->|Sự kiện v1| NS
    NS -->|Lỗi vĩnh viễn hoặc hết lượt thử| D[Kafka DLT]
```

Mô hình trên áp dụng khi đặt `NOTIFICATION_SERVICE_URL` cho Gateway. Spring Cloud Gateway là điểm vào của trình duyệt. Cấu hình URL qua biến môi trường, có thể dùng tên service trên mạng Compose. Lịch trình ví dụ trong đề MSS301 có Eureka. Dự án hiện dùng địa chỉ cấu hình tĩnh theo thiết kế đã duyệt, chưa triển khai Eureka hay Config Server.

- `config` cấu hình JWT, CORS, OpenAPI, thời gian chờ MongoDB và lỗi xác thực. Gateway và service đều xác thực JWT.
- `identity` gọi `GET /internal/v1/users/{id}` bằng khóa nội bộ, dùng ID lấy từ `sub`. Chỉ tài khoản ACTIVE với ID đúng mới được truy cập. Client dùng Spring RestClient, không chuyển tiếp khóa sang URL chuyển hướng.
- `notification/event` nhận dữ liệu bất đồng bộ từ Ticket. Xem [hợp đồng sự kiện, cách vận hành và xử lý lỗi](KAFKA_CONSUMER.md).
- [NEX-015](https://github.com/TuanThanh-dev19/Nexora-Microservices/issues/15) bổ sung [Audit Log cho 9 thao tác Ticket](AUDIT_SCOPE.md). Luồng này dùng topic, group, DLT và collection riêng. Việc tắt publisher không tắt ghi outbox trong SQL.
- `notification/controller` nhận request và trả DTO. `notification/service` kiểm tra phân trang và cập nhật trạng thái đã đọc. `notification/repository` chỉ cung cấp truy vấn theo người nhận. `common/exception` trả ProblemDetail.
- API chỉ truy vấn `notifications`. Hai trường `recipientId` và `ticketId` là ID tham chiếu. Service không có phụ thuộc JPA, JDBC hoặc quyền đọc database của service khác. Cùng database có `audit_events` và `notifications_quarantine`. Không có endpoint công khai cho hai collection này. Tài khoản ứng dụng có quyền ở cấp database, việc cách ly hộp thư dựa trên collection mà repository truy vấn.

| Trường | Ý nghĩa |
|---|---|
| `_id`, `legacySqlId` | ID hiện hành và ID SQL cũ nếu có |
| `recipientId`, `ticketId` | Người nhận và phiếu liên quan |
| `eventKey`, `type`, `notificationType` | Khóa sự kiện, loại hiện hành và trường tương thích dữ liệu cũ |
| `title`, `message`, `createdAt` | Nội dung và thời điểm tạo |
| `read`, `readAt` | Cờ tương thích và thời điểm đọc đầu tiên |

Hai unique sparse index bảo vệ `eventKey` và `legacySqlId` trong từng collection, kể cả giá trị null tường minh. Các truy vấn danh sách dùng index theo người nhận, thời gian tạo và ID, có thêm biến thể lọc theo `readAt`. Xem [quy trình chuyển dữ liệu, khôi phục và đối soát](../../infrastructure/mongodb/NOTIFICATION_MIGRATION.md).

## Hợp đồng HTTP

| API | Kết quả |
|---|---|
| `GET /api/v1/notifications?page=0&size=20&unreadOnly=false` | Trang dữ liệu của người gọi, sắp xếp `createdAt DESC, _id DESC`. Size từ 1 đến 100 |
| `GET /api/v1/notifications/unread-count` | Số bản ghi có `readAt` null hoặc chưa có trường này |
| `PATCH /api/v1/notifications/{notificationId}/read` | Đánh dấu đã đọc bằng một cập nhật MongoDB có điều kiện. Gọi lại giữ nguyên `readAt` |

```mermaid
sequenceDiagram
    participant G as Gateway
    participant N as Notification
    participant I as Identity
    participant M as MongoDB
    G->>N: PATCH /notifications/{id}/read + JWT
    N->>I: Kiểm tra tài khoản theo sub
    I-->>N: ID và trạng thái
    alt Tài khoản hợp lệ
        N->>M: findAndModify theo _id, recipientId và readAt null
        alt Đã cập nhật
            M-->>N: Bản ghi sau cập nhật
        else Không khớp
            N->>M: Tìm lại theo _id và recipientId
            M-->>N: Bản ghi đã đọc hoặc không có
        end
        N-->>G: 200 hoặc 404
    else Tài khoản không hợp lệ hoặc Identity gián đoạn
        N-->>G: 401 hoặc 503
    end
```

Sai tham số trả 400. JWT thiếu, sai hoặc tài khoản bị vô hiệu hóa trả 401. Tài nguyên không có và thông báo thuộc người khác đều trả 404. Lỗi kết nối Identity hoặc MongoDB trả 503. Lỗi dùng `application/problem+json`. Quyền quản trị không mở quyền đọc thông báo của người khác.

## Chạy local bằng PowerShell

Cần Java 21, Python 3.11, Docker Compose, tệp `.env` local đã cấu hình JWT và khóa nội bộ giống Identity, cùng MongoDB baseline. Từ thư mục gốc chạy các lệnh sau.

```powershell
docker compose -p nexora-baseline up -d mongodb
python -B infrastructure/mongodb/setup_notification.py
Push-Location services/notification-service
$env:RUN_MONGODB_IT = 'true'
.\mvnw.cmd verify
.\mvnw.cmd spring-boot:run
Pop-Location
```

Script tạo tài khoản `nexora_notification_app` với quyền readWrite trên `nexora_notification`, kiểm tra bị từ chối truy cập DB monolith và Ticket, rồi dùng lại cấu hình khi chạy lần sau. `NOTIFICATION_MONGO_URI` chỉ lưu trong `.env` local. Script không sao chép dữ liệu và không đổi mật khẩu hiện có. Cấu hình URI riêng nếu triển khai ngoài môi trường này.

Khởi động Identity ở cổng 8083 để sử dụng API. Kiểm tra [health](http://localhost:8086/actuator/health) và [Swagger UI](http://localhost:8086/swagger-ui.html). Để thử route mới, đặt `$env:NOTIFICATION_SERVICE_URL = 'http://127.0.0.1:8086'` trong cửa sổ PowerShell chạy Gateway trước khi khởi động Gateway. Xóa biến đó và khởi động lại Gateway để trở lại monolith. Hai kho dữ liệu chưa đồng bộ nên chỉ thực hiện trong môi trường thử nghiệm.

## Demo tích hợp MSS301

Dừng các tiến trình thử thủ công trước khi chạy [bộ kiểm thử qua Gateway](../../MICROSERVICES_MIGRATION_PLAN.md#chạy-lại-trên-powershell). Khi đã có đủ JAR, dữ liệu tài khoản Postman local và dependency frontend, chạy từ thư mục gốc.

```powershell
npm.cmd ci --prefix tests/e2e
python -B tests/e2e/run_gateway.py --browser
```

Script tạo MongoDB tạm cho Notification, ghi một thông báo mẫu cho tài khoản người báo và kiểm tra Gateway trả đúng khóa mẫu. Chrome đăng nhập, mở chuông, đánh dấu đã đọc và kiểm tra số chưa đọc giảm từ 1 xuống 0 trước khi chạy luồng Ticket. Dữ liệu mẫu được tạo trực tiếp trong container riêng. Bài kiểm tra này chưa chứng minh việc phát thông báo từ Kafka.

Để kiểm tra toàn bộ đường đi của sự kiện thật, chạy `python -B tests/e2e/run_gateway.py --kafka --browser`. Chế độ này tạo thêm broker tạm, bật cả hai cặp publisher và consumer trong các tiến trình thử. Chrome kiểm tra thông báo giải quyết phiếu vừa tạo. Script so sánh từng sự kiện đã phát với MongoDB và loại trừ bản ghi mẫu dùng để kiểm tra route. Kiểm tra audit đối chiếu actor, hành động và ticket với SQL nghiệp vụ rồi so UUID, thứ tự, thời điểm và hai snapshot với MongoDB.
