# Audit Log qua Kafka cho Ticket

[NEX-015](https://github.com/TuanThanh-dev19/Nexora-Microservices/issues/15) triển khai 9 thao tác Ticket đã duyệt. Kiểm kê tại commit `ff6de40` theo [mục 3 của Migration Plan](../../MICROSERVICES_MIGRATION_PLAN.md#3-hợp-đồng-api-và-giao-tiếp). Phạm vi kiểm kê là các controller HTTP của bốn service nghiệp vụ, không tính Gateway chuyển tiếp, script migration hoặc tác vụ quản trị trực tiếp trên database.

## Phạm vi khảo sát trước NEX-015

Monolith có [AuditEventRequested](../../backend/src/main/java/com/nexora/audit/event/AuditEventRequested.java), [listener chạy sau khi SQL commit](../../backend/src/main/java/com/nexora/audit/event/AfterCommitAuditEventListener.java) và [AuditEventService](../../backend/src/main/java/com/nexora/audit/service/AuditEventService.java). Chưa tìm thấy nơi phát sự kiện audit trong mã chạy thật. Listener ghi log nếu MongoDB lỗi sau khi SQL đã commit. Bản chụp ban đầu của `audit_events` rỗng.

[TicketOutboxWriter](../ticket-service/src/main/java/com/nexora/ticket/service/TicketOutboxWriter.java) hiện phát thông báo khi phân công và giải quyết. Hai sự kiện này không bao phủ các thao tác còn lại và không chứa đủ thông tin thay đổi để thay thế nhật ký. Không suy diễn lịch sử audit cho những thao tác đã xảy ra.

| Service | POST, PUT và PATCH | Ghi SQL | Phạm vi |
|---|---:|---:|---|
| Identity | 5 | 3 | Tạo tài khoản, sửa trạng thái, thay vai trò. Login và resolve-batch chỉ đọc |
| Catalog | 9 | 7 | Thêm và sửa địa điểm, loại thiết bị, tài sản, thay trạng thái tài sản. validate-ticket và resolve-batch chỉ đọc |
| Ticket | 18 | 18 | 9 thao tác với phiếu, 6 thao tác danh mục và phiên bản biểu mẫu, 3 thao tác hồ sơ kỹ thuật viên |
| Notification | 1 | 0 | Đánh dấu đã đọc chỉ cập nhật MongoDB |
| **Tổng** | **33** | **28** | Không có DELETE trong các controller này |

### Điều kiện trước khi bật trên dữ liệu local

Kiểm tra chỉ đọc trên `nexora_ticket` cho thấy Flyway đã áp dụng V1–V7, chưa có cột `event_sequence`. Cơ sở dữ liệu có 6 ticket, 36 dòng lịch sử chuyển trạng thái, 6 tệp và 0 dòng outbox. Mỗi phiếu có lịch sử SUBMIT, BEGIN_REVIEW, ASSIGN, START_WORK, RESOLVE và CLOSE. Các dòng lịch sử này không tương đương với bằng chứng đã phát sự kiện Kafka.

Khi triển khai trên dữ liệu cũ, dừng ghi, sao lưu và khôi phục thử SQL. Flyway của Ticket áp dụng [V8](../ticket-service/src/main/resources/db/migration/V8__ticket_outbox_order.sql) rồi [V9](../ticket-service/src/main/resources/db/migration/V9__ticket_audit_outbox.sql). Không sửa lịch sử Flyway. V9 tạo bảng mới, không suy diễn sự kiện cho các thao tác cũ.

## Chín thao tác đã triển khai

Mỗi yêu cầu ghi thành công tạo một sự kiện audit trong cùng transaction SQL. Phần dữ liệu đính kèm chỉ gồm metadata cần thiết. Các đường dẫn dưới đây dùng POST với tiền tố `/api/v1/tickets`, biến `{id}` là ID ticket.

| Đường dẫn | Hành động | Nội dung tối thiểu trong before và after |
|---|---|---|
| Gốc | SUBMIT | Không có trạng thái trước. Sau khi tạo lưu SUBMITTED và số tệp bằng chứng |
| `/{id}/review` | BEGIN_REVIEW | Trạng thái trước và sau khi duyệt |
| `/{id}/assign` | ASSIGN | Trạng thái, ID phân công và ID kỹ thuật viên mới |
| `/{id}/reassign` | REASSIGN | ID phân công, ID kỹ thuật viên cũ và mới. Trạng thái vẫn là ASSIGNED |
| `/{id}/start` | START_WORK | Trạng thái trước và sau, ID phân công |
| `/{id}/work-logs` | ADD_WORK_LOG | ID và loại work log vừa tạo |
| `/{id}/attachments` | UPLOAD_WORK_RESULT | ID các tệp thuộc lần upload. Một sự kiện cho cả yêu cầu |
| `/{id}/resolve` | RESOLVE | Trạng thái trước và sau, mã kết quả |
| `/{id}/close` | CLOSE | Trạng thái trước và sau khi đóng |

Điểm ghi tại [TicketCreateService](../ticket-service/src/main/java/com/nexora/ticket/service/TicketCreateService.java), [TicketWorkflowService](../ticket-service/src/main/java/com/nexora/ticket/service/TicketWorkflowService.java) và [TicketAttachmentUploadService](../ticket-service/src/main/java/com/nexora/ticket/service/TicketAttachmentUploadService.java). Tệp bằng chứng gửi cùng yêu cầu tạo phiếu thuộc sự kiện SUBMIT. Không tính là yêu cầu upload kết quả riêng.

## Hợp đồng và ranh giới dữ liệu

- Ticket giữ một outbox audit riêng trong database Ticket để lỗi Kafka của audit không chặn luồng thông báo. Tận dụng cơ chế claim, lease, retry và kiểm tra số lần thử của publisher hiện có. Ghi row trước khi transaction kết thúc. Khi không lưu được row, rollback cả thay đổi nghiệp vụ và áp dụng cơ chế dọn tệp đã có. Nếu broker lỗi sau commit, giữ row để phát lại.
- Dùng topic riêng `nexora.ticket.audit.v1`, key theo ticket ID, consumer group và DLT riêng. Dùng UUID `eventId` ổn định của row qua mọi lần phát lại, kèm phiên bản, nguồn, sequence và thời gian phát sinh. Payload chỉ chứa `actorId` từ danh tính đã xác thực, `action`, `targetType=TICKET`, `targetId`, `before` và `after` theo danh sách cho phép. Không nhận actor từ request body.
- Không gửi JWT, thông tin liên hệ, nội dung mô tả, ghi chú tự do, lý do dạng văn bản, tên tệp, storage key hoặc dữ liệu nhị phân. Không serialize toàn bộ entity. Giữ tương thích trường `reason` của bản ghi cũ. Chưa đưa lý do tự do vào sự kiện mới.
- Notification ghi vào `nexora_notification.audit_events`. Dùng UUID gốc làm `_id` cho bản ghi mới, giữ ID lịch sử. Chỉ thêm mới, không sửa lịch sử. UUID trùng nhưng nội dung khác phải đi DLT. Chỉ xác nhận offset sau ghi thành công, xác nhận bản sao tương đương hoặc broker xác nhận DLT. Không mở API audit công khai và không truy vấn chéo database.
- Đề xuất đợt sau cho 19 thao tác SQL còn lại. Mỗi service sở hữu outbox của mình. Xử lý login thất bại, truy cập bị từ chối và thao tác chỉ đọc thuộc phạm vi nhật ký bảo mật cần thống nhất riêng.

## Vận hành

| Biến | Mặc định | Dùng tại |
|---|---|---|
| `KAFKA_BOOTSTRAP_SERVERS` | `localhost:9092` | Cả hai service |
| `TICKET_AUDIT_TOPIC` | `nexora.ticket.audit.v1` | Cả hai service |
| `TICKET_AUDIT_PUBLISHER_ENABLED` | `false` | Ticket |
| `AUDIT_CONSUMER_ENABLED` | `false` | Notification |
| `AUDIT_CONSUMER_GROUP` | `nexora.notification.audit.v1` | Notification |
| `AUDIT_DLT_TOPIC` | `nexora.ticket.audit.v1.dlt` | Notification |

Ghi SQL luôn diễn ra trong transaction nghiệp vụ, kể cả khi publisher đang tắt. Khi tắt, các dòng chờ ở trạng thái `PENDING`. Poller audit và thông báo có lịch chạy độc lập, dùng chung cấu hình chu kỳ và ngưỡng cảnh báo. Hai luồng vẫn dùng chung broker và tài nguyên hệ thống. Khi broker ngừng hoạt động, cả hai có thể bị chậm.

Mỗi lần ghi sinh UUID mới, cố định trong row. Envelope v1 có `eventType=TICKET_AUDIT`, `eventKey=TICKET_AUDIT:<ticketId>:<eventId>`, `aggregateId`, `eventId`, `sequence`, `payloadVersion`, `createdAt`, `payload`. Trường `source` trong payload là `ticket-service`. Snapshot không có dữ liệu trước dùng `before: null`. Thời điểm lưu vào BSON có độ chính xác mili giây. Cùng ticket, dùng sequence để so thứ tự phát sinh khi đọc lại lịch sử.

Tạo hai topic audit trước khi bật. Cấp quyền ghi nguồn cho Ticket, đọc nguồn và ghi DLT cho Notification. Chỉ cấp quyền đọc DLT cho người xử lý sự cố vì bản tin lỗi giữ byte gốc, có thể chứa dữ liệu ngoài hợp đồng. Không dùng topic compact theo ticket ID. Giữ group và cả hai topic tách biệt với luồng hộp thư. Bật consumer trước publisher. Không đổi route Gateway để thử audit.

Consumer kiểm tra khóa Kafka, UUID, phiên bản, nguồn, actor, target và từng trường trong snapshot. Payload sai hợp đồng hoặc xung đột UUID đi DLT riêng. Lỗi tạm thời được thử tối đa 3 lần cách nhau 1 giây. Xem [cách đối chiếu và phát lại](KAFKA_CONSUMER.md#sự-cố-và-phát-lại). Theo dõi lag, DLT và backlog theo trạng thái bằng truy vấn sau.

```sql
SELECT status, COUNT_BIG(*) AS events, MIN(created_at) AS oldest
FROM dbo.ticket_audit_outbox
WHERE status <> 'PUBLISHED'
GROUP BY status;
```

## Sao lưu và rollback

Từ thư mục gốc với Docker, Python 3.11 và môi trường Python đã cài [dependency MongoDB](../../infrastructure/mongodb/requirements-notification.txt), dừng mọi writer trước khi thực hiện.

```powershell
python -B infrastructure/sqlserver/backup_ticket.py --offline
if ($LASTEXITCODE -ne 0) { throw 'SQL backup failed' }
python -B infrastructure/mongodb/migrate_notifications.py rehearse
if ($LASTEXITCODE -ne 0) { throw 'Mongo snapshot or reconciliation failed' }
```

- Script SQL dùng `COPY_ONLY`, checksum, `RESTORE VERIFYONLY`, đối chiếu SHA-256, restore sang SQL Server 2022 tạm không có mạng, chạy `DBCC CHECKDB` và so số dòng từng bảng. Lưu thư mục dưới `.data/backups/audit/`. Có thể kiểm tra lại bằng `python -B infrastructure/sqlserver/backup_ticket.py --verify <thư-mục>`. Script không có lệnh restore đè lên database đang chạy.
- Lệnh MongoDB nêu trên dùng cho mốc **trước khi bật consumer**. Công cụ [NEX-013](../../infrastructure/mongodb/NOTIFICATION_MIGRATION.md) kiểm tra đích theo bản chụp monolith và sẽ báo khác biệt sau khi có sự kiện mới. Sau khi hệ mới nhận ghi, phải sao lưu riêng database hiện hành và đối chiếu các sự kiện phát sinh. Sao lưu volume tệp riêng cùng mốc nếu cần phục hồi dữ liệu nghiệp vụ. Không commit archive và không gửi dữ liệu thật lên GitHub.
- Sự cố vận chuyển sau SQL commit thì dừng publisher audit và consumer audit, giữ outbox, DLT, offset và audit đã ghi. Sửa lỗi, bật lại consumer rồi publisher. Không đánh dấu các dòng chưa phát thành công bằng tay. Không xóa lịch sử khi nhận bản tin trùng.
- Khi buộc phải quay về bản ứng dụng cũ, đóng ghi, đối chiếu outbox, sao lưu phần mới rồi giữ nguyên schema V9 trong lúc điều tra. Bản cũ không ghi audit nên tránh mở ghi cho tới khi xử lý được khoảng trống này. Không hạ Flyway bằng cách xóa row hoặc bỏ bảng. Khi cần phục hồi từ backup, dựng database khác, kiểm tra dữ liệu phát sinh sau mốc sao lưu và tệp đính kèm, đối chiếu UUID với MongoDB trước khi chuyển kết nối. Không restore V7 đè lên lịch sử đang có.
- Đã kiểm tra nâng cấp bản sao V7 lên V9, khởi động Ticket, chạy CHECKDB rồi khôi phục ngược V7 trên SQL Server tạm. Cả 21 bảng ban đầu khớp số dòng. Không bật producer hay consumer trên dữ liệu local dùng chung.

## Điều kiện nghiệm thu

1. Đối chiếu chín hành động với SQL và MongoDB, bao gồm actor, ticket, trạng thái, thứ tự, UUID, thời gian và dữ liệu không được phép xuất hiện.
2. Kiểm tra 403, 404, stale version, rollback, tranh chấp đồng thời và upload lỗi. Không có audit thành công cho transaction thất bại. Kiểm tra dọn tệp và không tạo thêm thông báo khi chỉ phát audit.
3. Dừng broker, dừng MongoDB, phát lại sau lỗi giữa insert và commit offset, gửi UUID xung đột, payload sai phiên bản và mô phỏng DLT lỗi. Kiểm tra backlog, retry và khôi phục.
4. Chạy E2E trên dữ liệu tạm. So UUID của từng dòng outbox đã phát với audit document. Xác nhận số thông báo và quyền truy cập qua Gateway không thay đổi. Không chuyển route mặc định trong đợt audit.

## Chạy lại kiểm thử

Chạy từ thư mục gốc với Java 21, Docker và Python 3.11 trở lên. Hai lệnh E2E cần thêm các JAR, dữ liệu đăng nhập Postman và Chrome như [hướng dẫn demo](README.md#demo-tích-hợp-mss301).

```powershell
$env:RUN_SQLSERVER_IT = 'true'
$env:RUN_MONGODB_IT = 'true'
$env:RUN_KAFKA_IT = 'true'
$env:RUN_MIGRATION_IT = 'true'
foreach ($module in 'ticket-service', 'notification-service') {
    Push-Location "services/$module"
    try {
        .\mvnw.cmd verify
        if ($LASTEXITCODE -ne 0) { throw "Kiểm thử $module thất bại" }
    } finally { Pop-Location }
}
python -B tests/e2e/run_gateway.py --kafka --browser
python -B tests/e2e/run_gateway.py --browser
```

| Kiểm tra local | Kết quả NEX-015 |
|---|---|
| Ticket Service | 138 test đạt, gồm rollback SQL, dọn tệp và cô lập lỗi publisher |
| Notification Service | 99 test đạt, gồm 31 ca kiểm tra payload audit và 19 ca tích hợp consumer của cả hai luồng |
| Bật Kafka | 3 phiếu đóng, đủ 9 hành động. Đối chiếu 24 dòng audit với 24 document và 6 sự kiện thông báo với 6 thông báo |
| Tắt Kafka | 3 phiếu đóng, 23 dòng audit và 6 dòng thông báo chờ phát. Không ghi audit vào MongoDB |
| Cả hai chế độ | 62 thao tác OpenAPI, 59 request Postman và 114 assertion đạt. Chrome hoàn tất luồng xử lý ticket |

Kịch bản bật Kafka mới cấp địa bàn cho kỹ thuật viên thứ hai trong SQL tạm sau khi đã kiểm tra trường hợp không đủ điều kiện. Kịch bản này có thêm thao tác đổi kỹ thuật viên. Số dòng audit cần đối chiếu được tính từ lịch sử, work log và các lần upload của bài thử, không cố định ở 24. Kiểm thử chạy trên một broker, chưa kiểm tra chuyển đổi dự phòng đa broker.
