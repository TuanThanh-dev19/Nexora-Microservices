# Chuyển lịch sử Notification và Audit Log trên môi trường MSS301

[NEX-013](https://github.com/TuanThanh-dev19/Nexora-Microservices/issues/13) áp dụng cho bản chụp nhỏ của Compose `nexora-baseline`, MongoDB 8 và SQL Server đã qua Flyway V8. Script nạp bản chụp vào RAM. Không dùng trực tiếp cho cụm production hoặc khi vẫn có tác vụ ghi.

```mermaid
flowchart LR
    M[(nexora MongoDB)] -->|BSON và index| ETL[Python chạy offline]
    S[(nexora SQL)] -->|ID gốc| ETL
    I[(nexora_identity)] -->|ID người dùng| ETL
    T[(nexora_ticket)] -->|ID ticket| ETL
    ETL -->|Trước khi ghi| B[Bản sao hai phía]
    B -->|Khôi phục thử| R[(MongoDB tạm)]
    ETL -->|Sau khi đối chiếu| N[(nexora_notification)]
    G[Spring Cloud Gateway] -->|JWT khi thử route| A[Notification Service]
    A -->|REST nội bộ| U[Identity Service]
    A -->|Chỉ truy vấn notifications| N
```

## Quyền sở hữu và quy tắc chuyển

- Chỉ công cụ offline dùng tài khoản quản trị từ hai container local. Service Spring Boot giữ URI riêng, kiểm tra người nhận qua REST. Không thay đổi quyền, mã Java, Kafka hoặc cấu hình định tuyến.
- `notifications` nhận bản ghi có người nhận trong cả SQL monolith và Identity. Nếu có `ticketId`, ticket phải tồn tại trong cả monolith và Ticket. ID hợp lệ về mặt tham chiếu chưa đủ để chứng minh danh tính nếu đã tái sử dụng ID trước lần chụp đầu tiên.
- `notifications_quarantine` giữ nguyên BSON khi thiếu tham chiếu. Không tự gán người nhận, không hiển thị trên API. Nếu dữ liệu mới làm thay đổi phân loại, chạy lại trên đích hiện tại sẽ báo xung đột. Chỉ phục hồi vào hộp thư sau khi có bằng chứng về chủ sở hữu lịch sử và kiểm tra khóa trùng giữa hai collection.
- `audit_events` bảo toàn cả sự kiện hệ thống có `actorId` null và ảnh chụp `before` / `after`. Nếu có actor không xác minh được, công cụ dừng để điều tra. `targetType` và `targetId` là tham chiếu lịch sử, đối tượng có thể đã bị xóa.
- Công cụ sao chép nguyên byte BSON, gồm `_id`, kiểu số, thời gian, khóa sự kiện, trường cũ và trường mở rộng. Nếu có cả `read` và trạng thái theo `readAt` thì hai giá trị phải nhất quán. Dữ liệu trùng khớp được giữ nguyên, chỉ chèn phần thiếu. Dừng khi có bản ghi khác, bản ghi dư, index ngoài thiết kế hoặc collection nguồn bị thiếu.
- Inbox có 6 index tính cả `_id_`. Index theo `recipientId, readAt, createdAt DESC` thêm `_id DESC` theo thiết kế service. Collection cách ly giữ 6 index gốc. Audit có `_id_`, index theo target và thời gian, index sparse theo actor và thời gian, unique sparse theo `legacySqlId`.

## Sao lưu và chạy trên PowerShell

Chạy từ thư mục gốc bằng Python 3.11 trở lên. Chuẩn bị [tài khoản ứng dụng](../../services/notification-service/README.md) và các database Identity, Ticket. Dừng monolith, Notification, consumer và mọi tác vụ có thể thay đổi dữ liệu hoặc các ID liên quan. Giữ MongoDB và SQL Server đang chạy. Cờ `--offline` xác nhận người vận hành đã đóng ghi, không tự khóa database.

```powershell
python -m venv .data/notification-venv
$python = '.\.data\notification-venv\Scripts\python.exe'
& $python -m pip install -r infrastructure/mongodb/requirements-notification.txt
$tool = 'infrastructure/mongodb/migrate_notifications.py'
& $python -B infrastructure/mongodb/test_notifications.py
& $python -B $tool rehearse
```

Kiểm tra số liệu trước khi chạy bước ghi. Mỗi lệnh tạo bản sao trong thư mục mới dưới `.data/backups/notifications/` ngoại trừ `verify` và `rollback`. Bản sao chỉ gồm 2 collection nguồn và 3 collection đích liên quan. Không sao chép tài khoản, SQL, file đính kèm hoặc collection khác. Giữ thư mục chứa dữ liệu cá nhân ở nơi hạn chế truy cập, lưu thêm một bản ở ổ an toàn khi chuyển môi trường. Không đưa lên GitHub.

- `manifest.json` ghi UUID, index theo thứ tự trường, số lượng và SHA-256 của BSON giải nén theo thứ tự `_id`. Collection chưa tồn tại được ghi là null. Collection rỗng vẫn có tệp gzip và index.
- `rehearse` và `apply` đều đọc lại bản sao, khôi phục dữ liệu cùng index vào database tạm tên ngẫu nhiên, so khớp và xóa database tạm. `apply` kiểm tra lại nguồn, đích và danh sách ID trước khi ghi. Nếu có lỗi, giữ nguyên thư mục đã in ra để điều tra.
- Giữ đường dẫn của **từng lần apply**. Lần chạy lại trên đích đã đầy đủ sẽ lưu trạng thái đã chuyển làm mốc rollback của lần đó.

```powershell
& $python -B $tool apply --offline
if ($LASTEXITCODE -ne 0) { throw 'Kiểm tra bản sao và trạng thái ghi trước khi tiếp tục' }
& $python -B $tool verify
```

## Rollback có kiểm tra

Giữ hai phía ngừng ghi. Nếu đã bật route thử, bỏ biến `NOTIFICATION_SERVICE_URL` ở Gateway và khởi động lại Gateway sau khi đã đối chiếu. Khi đích phát sinh thay đổi, sao lưu trạng thái hiện tại và xử lý chênh lệch trước khi đổi route để giữ các lượt đọc mới. Công cụ không tự gộp hai lịch sử.

```powershell
$backup = Read-Host 'Nhập đường dẫn thư mục của lần apply cần hoàn tác'
& $python -B $tool rollback --backup $backup --offline
```

Khi có nhiều lần chuyển, hoàn tác từ lần mới nhất về lần cũ nhất. Sau mỗi lần, kiểm tra `rollback_verified` trước khi tiếp tục. Ví dụ, với hai lần chuyển local, hoàn tác lần bổ sung để trở về 12 thông báo hợp lệ và 55 bản ghi cách ly. Tiếp đó, hoàn tác lần đầu để trở về inbox rỗng ban đầu.

Rollback đọc bản sao đã kiểm tra, đối chiếu UUID, index và nội dung cả ba collection trước khi xóa. Chỉ gỡ các ID đã thêm, giữ bản ghi có sẵn và chỉ bỏ collection do lần chạy này tạo nếu đã rỗng và đúng UUID. Kiểm tra lại từng collection so với trạng thái ban đầu. Nguồn không bị sửa. Sau rollback, dùng `rehearse` để kiểm tra lại, vì `verify` yêu cầu đích đã chuyển đủ.

MongoDB standalone không có transaction xuyên collection. Với lần ghi bị ngắt, công cụ chỉ chấp nhận tập con khớp bản chụp và có đủ bằng chứng tạo collection. Nếu sự cố xảy ra giữa lúc tạo collection và lưu UUID, hoặc checksum, UUID hay dữ liệu không khớp, dừng để kiểm tra thủ công. Không xóa cưỡng bức, không chạy lại với mục đích ghi đè. Với sự cố mất database, dùng bản sao để khôi phục vào môi trường cô lập bằng `notification_snapshot.load` và `rehearse` để xác nhận khả năng phục hồi trước khi lập kế hoạch phục hồi riêng.

## Kiểm thử và kết quả local

- Workflow CI được cấu hình chạy 10 ca trên MongoDB 8 tạm. Có audit mẫu lồng nhau, Decimal128, Int64 lớn, ObjectId, người nhận thiếu, ticket tùy chọn, index unique, chạy lặp, ghi dở, bản sao hỏng, đổi UUID và thay đổi sau chuyển.
- Dùng JAR đã build của backend, Identity, Notification, Gateway cùng 6 tài khoản trong môi trường Postman local. Để trống các cổng 8080, 8081, 8083, 8086 rồi chạy `python -B tests/e2e/verify_notification_migration.py`. Script khởi động và dừng các tiến trình thử, chỉ đổi route trong tiến trình Gateway đó. Sau đăng nhập, chỉ GET dữ liệu thông báo. Kiểm thử PATCH dùng [fixture riêng](../../services/notification-service/README.md#demo-tích-hợp-mss301).
- Lần đầu chuyển 67 thông báo. Trong lúc chạy lại backend, bài kiểm thử phân công ticket dùng SQL tạm nhưng listener sau commit tạo thêm 1 thông báo trên MongoDB local. `verify` phát hiện chênh lệch. Lần chuyển bổ sung giữ nguyên dữ liệu trước đó và cách ly bản ghi mới. `TicketActionSqlServerIntegrationTest` nay dùng MongoDB Testcontainers riêng và kiểm tra đích ghi của listener.
- Kết quả cuối có 68 thông báo. 12 thông báo hợp lệ đều chưa đọc. 56 thông báo thiếu cả hai tham chiếu được cách ly. SHA-256 của chuỗi BSON sắp xếp theo byte ở nguồn và hai collection gộp lại khớp nhau. Cả 6 tài khoản có kết quả giống nhau ở hai API cho danh sách, bộ lọc chưa đọc, số chưa đọc và phân trang. Nguồn audit rỗng, đã đối chiếu 4 index và kiểm thử nội dung bằng dữ liệu mẫu tách biệt.
- Đã dựng lại cả hai lần chuyển từ bản sao local trên một container tạm riêng. Kết quả chuyển khớp dữ liệu và index ở đích thật. Sau hai lần rollback theo thứ tự ngược, toàn bộ BSON, index và UUID ở đích thử khớp trạng thái ban đầu của container đó. Tài khoản ứng dụng local đọc được inbox và bị MongoDB từ chối đọc dữ liệu monolith lẫn Ticket.
- Bản chụp không tự cập nhật. Trước khi chuyển lưu lượng thật phải đối chiếu các thay đổi phát sinh, thử consumer Kafka với sự kiện trùng và lỗi, xác nhận phạm vi audit và kiểm tra lại quyền theo người nhận.
