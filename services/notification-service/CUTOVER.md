# Diễn tập chuyển API thông báo qua Spring Cloud Gateway

[NEX-016](https://github.com/TuanThanh-dev19/Nexora-Microservices/issues/16) kiểm tra đường đi của `/api/v1/notifications` và các đường dẫn con ở giai đoạn 7. **Chưa chuyển lưu lượng thật.** Cấu hình mặc định vẫn trỏ về monolith. Bài tập MSS301 dùng một Gateway tại một thời điểm nên có gián đoạn khi khởi động lại.

```mermaid
flowchart LR
    C[Client thử nghiệm] -->|JWT| G[Gateway 8080]
    G -->|A trước và sau rollback| M[Monolith 8081]
    G -->|B| N[Notification 8086]
    G -->|Đăng nhập| I[Identity 8083]
    N -->|REST nội bộ| I
    M --> S[(Bản sao nexora)]
    N --> T[(Bản sao nexora_notification)]
    S --- D[Đối soát offline khi đóng ghi]
    D --- T
```

## Chạy lại từ thư mục gốc

Dùng JDK 21, Python 3.11, Docker, Compose `nexora-baseline` với SQL Server và MongoDB đang chạy. Chuẩn bị `.env`, sáu tài khoản trong môi trường Postman local và các JAR theo [hướng dẫn E2E](../../MICROSERVICES_MIGRATION_PLAN.md#chạy-lại-trên-powershell). Dừng các ứng dụng ghi dữ liệu, cả publisher, consumer và tác vụ định kỳ. Để trống 8080, 8081, 8083 và 8086. Cờ `--offline` xác nhận thao tác của người vận hành, không tự khóa hệ thống.

Chạy lần lượt trong PowerShell. Dừng ngay nếu một lệnh lỗi. Chọn đúng thư mục MongoDB vừa được in sau lệnh `rehearse`.

```powershell
python -m venv .data/notification-venv
$python = '.\.data\notification-venv\Scripts\python.exe'
& $python -m pip install -r infrastructure/mongodb/requirements-notification.txt
& $python -B infrastructure/mongodb/test_notifications.py
& $python -B infrastructure/sqlserver/backup_ticket.py --offline
& $python -B infrastructure/mongodb/migrate_notifications.py rehearse
& $python -B infrastructure/mongodb/migrate_notifications.py verify
$backup = Read-Host 'Nhập đường dẫn thư mục rehearse vừa khôi phục thử thành công'
& $python -B tests/e2e/rehearse_notification_cutover.py --offline --backup $backup
```

- SQL Server tạo bản sao `COPY_ONLY` của **nexora_ticket** dưới `.data/backups/audit/`, kiểm tra checksum, khôi phục trong container tạm, chạy `DBCC CHECKDB` và so sánh số dòng từng bảng. Thử lại bằng `& $python -B infrastructure/sqlserver/backup_ticket.py --verify $sqlBackup` với `$sqlBackup` là thư mục đã lưu.
- [Bản sao MongoDB](../../infrastructure/mongodb/NOTIFICATION_MIGRATION.md) dưới `.data/backups/notifications/` gồm hai collection ở nguồn và ba ở đích. Đối chiếu SHA-256, BSON, index và UUID với môi trường gốc trước khi bắt đầu. Collection khôi phục trong container mới có UUID mới. Trong từng môi trường, thay đổi UUID giữa hai lần chụp làm bài thử dừng.
- Chương trình chỉ ghi vào bản sao MongoDB tạm có xác thực, mỗi ứng dụng dùng một tài khoản theo database. Các kết nối SQL dùng dữ liệu local để kiểm tra tham chiếu và đăng nhập. Tắt Flyway, bootstrap admin, backfill và hai consumer trong phiên thử. Không đưa mật khẩu, nội dung bản chụp, token hay môi trường Postman vào Git.
- Dùng bộ nhớ cho toàn bộ dữ liệu mẫu. Thư mục `drill-*/initial`, `forward` và `rollback` chứa dữ liệu thử, được kiểm tra bằng cách nạp lại và khôi phục vào database tạm. **Không dùng các thư mục này để phục hồi dữ liệu thật.** Bảo vệ cả bản sao thật và bản sao thử như dữ liệu gốc.

## Cách kiểm tra chuyển và quay lại

1. Chạy Gateway với `NOTIFICATION_SERVICE_URL=http://127.0.0.1:8081`. So sánh trực tiếp API monolith với Gateway cho sáu tài khoản, cả phân trang, bộ lọc chưa đọc và tổng số. Kiểm tra toàn bộ hộp thư hợp lệ được bao phủ. Tạo một thông báo thử đã khớp ở hai phía, lưu mốc đầu, đọc qua monolith rồi thêm hai thông báo ở nguồn.
2. Dừng Gateway. Lưu mốc trước khi chuyển. Chỉ nhận bản ghi nguồn mới hợp lệ hoặc cách ly theo tham chiếu SQL, audit mới dạng ghi thêm và lần đọc đầu tiên. Giữ nguyên BSON nghiệp vụ. Kiểm tra đích không bị ghi ngoài dự kiến. Sau khi đồng bộ, so toàn bộ kết quả với trạng thái dự kiến.
3. Khởi động Gateway với `NOTIFICATION_SERVICE_URL=http://127.0.0.1:8086`. So sánh lại các API bằng sáu JWT đã cấp, thử đăng nhập mới, kiểm tra thời điểm đọc cũ và đánh dấu đã đọc thêm một bản ghi. Kiểm tra người dùng khác bị từ chối, gọi lặp giữ nguyên `readAt` và monolith không bị thay đổi. Dừng Notification, thử GET và PATCH, yêu cầu cả hai trả 503 với `application/problem+json` và không ghi sang hệ cũ.
4. Dừng Gateway. Lưu mốc rollback. Chỉ đưa lần đọc đầu tiên của thông báo đã đối chiếu về monolith, kiểm tra `_id`, người nhận và `readAt` còn trống trước khi ghi. Dừng nếu có thêm sự kiện Kafka, mất bản ghi, sửa audit, đổi người nhận, phân loại lại dữ liệu cách ly hoặc thay đổi thời điểm đọc cũ. Không xóa dữ liệu để ép khớp.
5. Khởi động lại Gateway trỏ về 8081 trong khi Notification đã dừng. So sánh hộp thư, kiểm tra gọi lại PATCH trả đúng thời điểm đọc từ 8086. Kiểm tra lại năm collection gốc, tập ID tham chiếu và trạng thái outbox đã khảo sát. Khi thoát, script dừng các tiến trình và container do nó tạo.

## Bằng chứng trên môi trường local

| Phạm vi | Kết quả |
|---|---|
| SQL Ticket V7 → V9 | Khôi phục thử V7 với 21 bảng, nâng cấp bản sao lên V9 rồi phục hồi về V7. Sau khi nâng local, 19 bảng nghiệp vụ khớp dữ liệu, hai outbox trống. Bản sao V9 khôi phục đủ 22 bảng và qua CHECKDB. |
| MongoDB gốc trước và sau | 68 thông báo nguồn khớp 12 thông báo hợp lệ chưa đọc và 56 bản ghi cách ly. Hai phía đều không có audit lịch sử. |
| Kiểm thử migration | 13 bài đạt trên MongoDB 8, gồm cả bản sao hỏng, ghi ngoài dự kiến, tái sử dụng ID, thay đổi index và UUID. |
| Bản sao sau chuyển | 15 thông báo hợp lệ, 14 chưa đọc. Hai thông báo mới và một lần đọc đã được đồng bộ. |
| Bản sao sau rollback | 15 thông báo hợp lệ, 13 chưa đọc. Cả hai lần đọc giữ nguyên thời điểm, 56 bản ghi vẫn cách ly. |
| Phiên đăng nhập | Sau mỗi lần khởi động lại Gateway, cả 6 JWT cũ dùng được và 6 phiên đăng nhập mới truy vấn được số chưa đọc. Một lượt trước gặp 401 khi đăng nhập sau rollback. Chưa xác định nguyên nhân, cần dừng nếu tái diễn. |
| Quyền và lỗi | Thiếu JWT trả 401, đọc thay người khác trả 404. Khi dừng service, GET và PATCH trả 503 với loại lỗi `service-unavailable`, không chuyển ngầm về monolith. Nếu upstream đã trả HTTP, Gateway giữ nguyên mã và nội dung, kể cả lỗi 500. |

Chạy riêng `python -B tests/e2e/run_gateway.py --kafka --browser` theo [hướng dẫn tích hợp](README.md#demo-tích-hợp-mss301). Bộ này dùng Ticket SQL, Kafka và MongoDB tạm, kiểm tra 62 thao tác OpenAPI, 59 request với 114 assertion Postman và luồng Chrome. Đã khớp 6 sự kiện với hộp thư và 24 bản ghi audit của 9 thao tác với MongoDB. Bài thử này không đo độ trễ consumer trên môi trường thật.

## Kiểm tra khi đóng ghi

Trong bài E2E Kafka, script dừng Gateway sau khi các client hoàn tất, giữ publisher và consumer hoạt động để xử lý nốt sự kiện. Sau khi đối chiếu SQL với MongoDB, kiểm tra hai lần độc lập bằng Kafka CLI trên broker KRaft tạm. Cả hai lần đo đều khớp.

| Luồng | SQL đã phát | Offset cuối của partition 0, 1, 2 | Lag | Offset cuối DLT |
|---|---:|---|---|---|
| Thông báo | 6/6 | 2, 0, 4 | 0, 0, 0 | 0, 0, 0 |
| Audit | 24/24 | 8, 0, 16 | 0, 0, 0 | 0, 0, 0 |

Để kiểm tra môi trường local, chặn toàn bộ đầu vào ghi nghiệp vụ và đợi xử lý hết hàng đợi. Giữ group hoạt động khi đo. Dùng đúng container Kafka của hệ này có `kafka-get-offsets` và `kafka-consumer-groups` (đã thử Confluent 7.7.1). Địa chỉ bootstrap được phân giải **bên trong container**. Script đọc SQL từ Compose `nexora-baseline`. Tên topic, DLT và group lấy từ biến môi trường của tiến trình Python, mặc định theo [Notification](KAFKA_CONSUMER.md) và [Audit](AUDIT_SCOPE.md). Nếu ứng dụng đọc cấu hình riêng từ file, xuất đúng các biến trên vào phiên PowerShell trước khi chạy.

```powershell
python -B tests/e2e/test_delivery_window.py
$broker = Read-Host 'Tên container Kafka đang phục vụ hệ local'
python -B tests/e2e/check_delivery_window.py --offline --broker $broker --bootstrap 127.0.0.1:29092 --partitions 3
if ($LASTEXITCODE -ne 0) { throw 'Giữ đóng ghi và kiểm tra nguyên nhân' }
```

Script chỉ đọc. Nó yêu cầu V8 và V9, cả hai outbox đều đã phát hết, đủ partition và consumer đang được gán. Partition chưa có offset commit chỉ được chấp nhận khi offset cuối bằng 0. Mọi DLT có offset cuối khác 0 đều cần rà soát, kể cả khi retention đã xóa bản tin cũ. Không reset offset hay xóa DLT để vượt kiểm tra. Hai mẫu ổn định chưa chứng minh từng UUID đã tới đúng người nhận, cần đối chiếu tài liệu MongoDB như trong E2E.

## Điều kiện chuyển thật và xử lý sự cố

- **Chưa chuyển route mặc định.** Local đã lên V9 theo [quy trình audit](AUDIT_SCOPE.md), chưa có broker Kafka thường trực. Chạy thiếu broker trả `HOLD` kể cả khi SQL không có bản ghi chờ. Không dùng kết quả broker thử để duyệt môi trường khác.
- Nếu nâng cấp lỗi, giữ đóng ghi và tắt cả hai publisher. Kiểm tra bản sao V7 bằng `backup_ticket.py --verify`, phục hồi vào SQL Server riêng, đối chiếu các bảng, tệp và mọi thay đổi sau thời điểm sao lưu trước khi đổi kết nối. Không sửa lịch sử Flyway hoặc phục hồi đè V7 lên V9.
- Đóng ghi nghiệp vụ, đợi cả hai outbox không còn trạng thái khác `PUBLISHED`, kiểm tra từng sự kiện với document tương ứng, độ trễ của từng partition về 0 và không còn bản tin DLT chưa xử lý. Ghi lại offset và dừng các tác vụ ghi trước khi chụp. Xem [quy trình xử lý Kafka](KAFKA_CONSUMER.md). Không suy ra đủ dữ liệu chỉ từ tổng số dòng.
- Lấy bản sao mới và thử khôi phục. Nếu hai phía đã lệch, giữ đóng ghi, xác định nguồn của từng thay đổi và đối soát trên bản sao trước. Công cụ này yêu cầu mốc ban đầu khớp hoàn toàn, không tự sửa dữ liệu thật. Không chạy hai hệ ghi song song.
- Khi thử route thật, giữ monolith ở chế độ chỉ đọc. Nếu kiểm tra quyền, nội dung, số chưa đọc hoặc sức khỏe thất bại, dừng nhận yêu cầu và chụp lại cả hai phía. Nếu chưa phát sinh ghi, xác nhận dữ liệu còn khớp rồi trả biến route về giá trị đã lưu, khởi động lại Gateway và kiểm tra trước khi mở ghi.
- Nếu đã có ghi, giữ bản sao sau sự cố và đối soát từng thay đổi trên bản khôi phục cô lập. Xác nhận các lần đọc theo người nhận và thời điểm. Với sự kiện chỉ có ở đích, cần phương án chuyển riêng được duyệt hoặc khôi phục Notification để tiếp tục phục vụ. Không chạy rollback của lần nạp lịch sử để xóa các ghi mới. Chỉ mở lại một phía khi đã kiểm chứng đầy đủ dữ liệu, quyền và đường đi của yêu cầu.
