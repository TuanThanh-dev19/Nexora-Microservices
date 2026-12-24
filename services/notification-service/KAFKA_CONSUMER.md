# Nhận sự kiện Ticket bằng Spring Kafka

[NEX-014](https://github.com/TuanThanh-dev19/Nexora-Microservices/issues/14) nối [Ticket Outbox](../../MICROSERVICES_MIGRATION_PLAN.md) với hộp thư Notification. Ticket xác định người nhận trong transaction nghiệp vụ. Notification chỉ đọc sự kiện và ghi MongoDB của mình. Identity vẫn xác thực tài khoản hiện hành khi người dùng truy cập hộp thư qua Gateway. Consumer không gọi SQL, không dùng entity JPA của Ticket và không cần JWT người dùng.

## Hợp đồng v1

Kafka key là chuỗi UTF-8 biểu diễn `aggregateId` thập phân. Value là một JSON object tối đa 64 KiB. Consumer nhận byte thô để cả bản tin không giải mã được vẫn đi qua quy trình xử lý lỗi. Envelope gồm UUID `eventId`, `eventKey`, `eventType`, `aggregateId`, `sequence`, `payloadVersion` bằng 1, `createdAt` có múi giờ và `payload`. ID và sequence là số nguyên dương 64 bit. `payload.ticketId` phải khớp cả aggregate và Kafka key.

| Sự kiện | Khóa nghiệp vụ | Người nhận | Trường riêng khác |
|---|---|---|---|
| TICKET_ASSIGNED | `TICKET_ASSIGNED:<ticketId>:<assignmentId>` | `technicianId` | `assignmentId`, `assignedByUserId` |
| TICKET_RESOLVED | `TICKET_RESOLVED:<ticketId>:<historyId>` | `reporterId` | `historyId`, `resolvedByUserId`, `outcome`, `resolutionSummary` |

Cả hai payload có `ticketNumber` và `ticketTitle`. Thông báo giữ tiêu đề và nội dung tiếng Việt của monolith. Nội dung xử lý chi tiết không xuất hiện trong hộp thư. Các trường mở rộng được bỏ qua. Phiên bản chưa hỗ trợ, JSON lỗi hoặc trùng tên trường, số sai kiểu, sai khóa và thiếu trường bắt buộc đi thẳng đến DLT.

## Ghi một lần cho mỗi thông báo

```mermaid
sequenceDiagram
    participant K as Kafka
    participant C as Notification
    participant M as MongoDB
    participant D as DLT
    K->>C: Sự kiện theo ticketId
    C->>C: Kiểm tra envelope và payload
    C->>M: Kiểm tra khóa cách ly, insert vào notifications
    alt MongoDB xác nhận hoặc đã có thông báo tương đương
        C->>K: Commit offset
    else Lỗi vĩnh viễn hoặc đã hết lượt thử
        C->>D: Gửi lại key, value và metadata nguồn
        alt Broker xác nhận
            C->>K: Commit offset
        else Gửi thất bại hoặc timeout
            C->>K: Giữ offset để đọc lại
        end
    end
```

- Kafka có thể giao nhiều lần. Không có transaction chung giữa Kafka và MongoDB. Consumer yêu cầu MongoDB xác nhận ghi và index unique theo `eventKey` khi khởi động. Với sự kiện mới, `_id` là chuỗi UUID `eventId`. Các ObjectId đã chuyển vẫn hợp lệ.
- Mỗi lần giao chỉ thử `insert`. MongoDB bảo vệ đồng thời hai khóa. Khi trùng, consumer tìm theo cả hai khóa và chỉ coi là phát lại nếu có đúng một document khớp `eventKey`, người nhận, ticket, loại, tiêu đề và nội dung. Giữ nguyên ID, thời điểm tạo, `read` và `readAt`. Trùng khóa nhưng khác thông báo đi DLT với lý do `EVENT_CONFLICT`.
- Khóa trong `notifications_quarantine` bị từ chối với lý do `QUARANTINED_KEY`. Giữ collection này bất biến khi consumer chạy. Dừng consumer trước khi [chuyển dữ liệu hoặc phục hồi](../../infrastructure/mongodb/NOTIFICATION_MIGRATION.md). Không dùng rollback của bản chụp cũ để xóa thông báo mới.
- Hai sự kiện khác nhau đều có giá trị lịch sử, kể cả khi bản tin cũ được phát lại sau bản tin mới. `sequence` không phải bộ đếm liên tục theo ticket. API sắp theo `createdAt` của sự kiện và `_id` giảm dần. Không suy diễn trạng thái hiện tại của ticket từ thứ tự giao.

## Cấu hình và vận hành

| Biến | Mặc định | Phạm vi |
|---|---|---|
| `KAFKA_BOOTSTRAP_SERVERS` | `localhost:9092` | Hai service |
| `TICKET_OUTBOX_TOPIC` | `nexora.ticket.events.v1` | Hai service |
| `TICKET_OUTBOX_ENABLED` | `false` | Publisher của Ticket |
| `NOTIFICATION_CONSUMER_ENABLED` | `false` | Listener của Notification |
| `NOTIFICATION_CONSUMER_GROUP` | `nexora.notification.v1` | Dùng chung cho các replica cùng môi trường |
| `NOTIFICATION_DLT_TOPIC` | `nexora.ticket.events.v1.notification.dlt` | Topic riêng cho lỗi Notification |

1. Kiểm tra URI MongoDB đích, bản chụp, khóa cách ly và backlog SQL. Dùng dữ liệu thử riêng khi chạy demo. Chỉ cho phép Ticket và tác vụ phát lại đã kiểm soát ghi topic nguồn vì consumer tin cậy ID người nhận từ producer.
2. Tạo hai topic riêng trước khi bật. Dùng chính sách lưu theo thời gian, tránh compact theo ticket ID vì một ticket có nhiều sự kiện. Chọn retention đủ cho thời gian gián đoạn, replication và min ISR phù hợp cụm. Cấp quyền đọc topic nguồn, dùng group và ghi DLT cho Notification. DLT chứa payload gốc nên giới hạn quyền đọc và thời gian lưu.
3. Cấu hình broker và bảo mật qua môi trường Spring Kafka. Bật consumer trước rồi bật publisher, khởi động lại từng service tương ứng. Consumer đọc từ offset đã commit. Group mới bắt đầu từ bản tin sớm nhất còn lưu. Đổi group có thể phát lại toàn bộ lịch sử. Giữ route mặc định cho đến khi đối soát xong.
4. Theo dõi consumer lag theo partition, số bản tin DLT, backlog Ticket và lỗi MongoDB. Health HTTP không chứng minh listener đang theo kịp. Khi cần dừng, tắt publisher để các dòng mới ở lại outbox, sau đó dừng consumer hoặc đặt `NOTIFICATION_CONSUMER_ENABLED=false` rồi khởi động lại. Giữ nguyên group, offset và dữ liệu đã ghi.

### Sự cố và phát lại

Consumer dùng `ack-mode=record`, tắt auto-commit. Lỗi ghi tạm thời được thử tối đa 3 lần tính cả lần đầu, cách nhau 1 giây. Sau đó gửi nguyên key và value đến DLT với bốn header UTF-8 là `source-topic`, `source-partition`, `source-offset`, `reason`. Không sao chép header tùy ý hoặc stack trace. Producer DLT dùng `acks=all` và idempotence.

Nếu chưa nhận xác nhận DLT, consumer không bỏ qua bản tin. Partition có thể bị chặn cho đến khi broker, quyền hoặc giới hạn kích thước được sửa. Một lỗi giữa lúc ghi DLT và commit offset có thể tạo nhiều bản sao DLT. Đối chiếu bộ ba topic, partition, offset trước khi phát lại.

Sau khi xử lý lỗi hạ tầng, kiểm tra bản tin `DELIVERY_FAILED` với outbox. Phát lại đúng key và byte gốc vào topic nguồn bằng producer được cấp quyền. Giữ nguyên UUID và khóa nghiệp vụ. Kiểm tra document theo khóa, người nhận, trạng thái đã đọc và offset sau khi phát. Với xung đột, khóa cách ly hoặc schema lỗi, xác minh dữ liệu gốc trước khi quyết định xử lý. Không tự động quay vòng DLT về nguồn.

## Kiểm thử local

Chạy ở thư mục gốc với Java 21 và Docker. Cần các JAR và cấu hình Postman, Chrome như [demo Gateway](README.md#demo-tích-hợp-mss301) cho bước E2E.

```powershell
$env:RUN_KAFKA_IT = 'true'
$env:RUN_MONGODB_IT = 'true'
Push-Location services/notification-service
.\mvnw.cmd verify
Pop-Location
python -B tests/e2e/run_gateway.py --kafka --browser
```

- NEX-014 đạt 62 test, gồm 27 ca hợp đồng và cấu hình, 13 ca tích hợp Kafka với MongoDB, 22 ca API và nghiệp vụ hiện có. Kiểm tra phát lại sau restart listener, 12 luồng ghi đồng thời, ObjectId cũ, xung đột, cách ly, sai thứ tự, tạm dừng từng container, lỗi sau insert, hết lượt retry, DLT thất bại và phục hồi.
- E2E dùng SQL Server, hai MongoDB và Kafka tạm với 3 partition. Kiểm tra 62 thao tác OpenAPI, 59 request Postman với 114 assertion, 3 ticket đóng và 6 thông báo khớp UUID, khóa nghiệp vụ, người nhận. Chrome đọc thông báo giải quyết phiếu qua Gateway.
- Thử nghiệm một broker kiểm tra mất kết nối và phục hồi. Chưa kiểm chứng failover đa broker, mất dữ liệu do hết retention hoặc chuyển lưu lượng production. Xem [luồng audit NEX-015](AUDIT_SCOPE.md) để biết cấu hình và cách kiểm thử bổ sung.
