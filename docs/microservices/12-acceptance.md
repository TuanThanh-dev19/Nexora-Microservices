# Nghiệm thu Nexora MSS301

## Chọn môi trường

| Nhu cầu | Cách chạy | Dữ liệu |
| --- | --- | --- |
| Phát triển với dữ liệu giữ lại | [Hướng dẫn Docker Compose](../../infrastructure/docker/README.md) | Project `nexora-stack` với admin khởi tạo trong `.env.stack` |
| Trình bày trên lớp | `python -B tests/e2e/accept_stack.py --demo` | Tài khoản theo vai trò, địa điểm, loại sự cố và kỹ thuật viên tạm |
| Chạy nghiệm thu tự động | `python -B -u tests/e2e/accept_stack.py` | Project ngẫu nhiên và 5 volume mới, xóa khi kết thúc |
| Kiểm tra dữ liệu đã tách từ monolith | Xem mục đối soát bên dưới | Project `nexora-baseline` và thư mục tệp đã sao chép |

### Chuẩn bị từ bản checkout mới

Dùng Docker Desktop ở chế độ Linux containers x86-64, Compose v2 hỗ trợ `--wait`, Python 3.11+, Node.js 22 hoặc 24, npm và Google Chrome. Cần Internet lần đầu để tải image, Maven, npm và Newman. Chạy PowerShell từ thư mục gốc trong phiên không có biến của hệ thống khác. Đảm bảo cổng 8080 và 5173 trống. Nếu đã chạy stack phát triển, dừng bằng `docker compose --env-file .env.stack -f compose.stack.yaml stop` trước.

```powershell
$env:COMPOSE_PARALLEL_LIMIT = '2'
npm.cmd ci --prefix tests/e2e
python -B -u tests/e2e/accept_stack.py
```

Có thể dùng Chromium do Playwright cài như CI. Chạy `npx.cmd playwright install chromium` tại `tests/e2e` rồi đặt `$env:E2E_BROWSER = 'chromium'` trước khi chạy từ thư mục gốc. Nếu lỗi, kiểm tra tên project được in đầu phiên. Script chỉ dọn project tạm do chính nó tạo, kể cả khi test lỗi. Khi tiến trình bị ngắt đột ngột, kiểm tra `docker compose ls -a` và nhãn project trước khi xử lý tài nguyên còn lại.

### Demo trực tiếp

1. Chạy `python -B tests/e2e/accept_stack.py --demo`. Giữ cửa sổ PowerShell mở. Mở tệp thông tin đăng nhập tạm tại đường dẫn script in ra. Không đưa tệp này lên Git hoặc chia sẻ màn hình có mật khẩu.
2. Mở [trang đăng nhập](http://localhost:5173/login) trên ba phiên trình duyệt riêng. Các cặp khóa trong tệp có dạng `requesterEmail` và `requesterPassword`, tương tự với `manager` và `technician`.
3. Với requester, chọn **Tạo phiếu**, loại sự cố Gateway safety và Campus chính. Nhập tiêu đề, mô tả, Impact scope và đính kèm `tests/postman/fixtures/valid.png`. Ghi lại mã phiếu.
4. Với manager, mở phiếu, chọn **Bắt đầu xem xét**, sau đó **Phân công** cho kỹ thuật viên khả dụng. Tài khoản ineligibleTechnician được đặt không khả dụng để minh họa điều kiện phân công.
5. Với technician, mở công việc của mình, chọn **Bắt đầu xử lý**, **Thêm nhật ký**, tải `tests/postman/fixtures/valid.jpg` rồi **Hoàn tất xử lý** với mô tả kết quả.
6. Với requester, tải lại trang, kiểm tra chuông thông báo, mở ảnh kết quả rồi **Đóng phiếu**. Với manager, kiểm tra trạng thái đã đóng trong báo cáo và xuất CSV.
7. Nhấn Enter trong PowerShell để dừng demo và xóa dữ liệu tạm. Muốn tiếp tục dùng stack phát triển đã tạo trước đó, chạy lại lệnh up trong hướng dẫn Docker Compose.

## Thành phần và ranh giới giao dịch

```mermaid
flowchart LR
  B[Trình duyệt] --> W[Nginx 5173]
  W --> G[Spring Cloud Gateway 8080]
  G --> I[Identity]
  G --> C[Catalog]
  G --> T[Ticket Operations]
  G --> N[Notification]
  C -->|REST| I
  T -->|REST| I
  T -->|REST| C
  N -->|REST| I
  I --> IS[(SQL nexora_identity)]
  C --> CS[(SQL nexora_catalog)]
  T --> TS[(SQL nexora_ticket)]
  T --> TM[(Mongo nexora_ticket)]
  T --> F[(uploads)]
  T -->|Hai publisher đọc outbox| K[Kafka]
  K -->|Thông báo và audit| N
  N --> NM[(Mongo nexora_notification)]
```

Các quan hệ trong ERD dưới đây mô tả dữ liệu chính trong từng miền. Các mã người dùng, địa điểm và thiết bị lưu ở Ticket là tham chiếu logic được xác minh qua REST. Việc kiểm tra và ghi giữa hai service vẫn có thể gặp thay đổi đồng thời.

```mermaid
erDiagram
    APP_USERS ||--o{ USER_ROLES : receives
    ROLES ||--o{ USER_ROLES : grants
    LOCATIONS ||--o{ ASSETS : contains
    EQUIPMENT_TYPES ||--o{ ASSETS : classifies
    INCIDENT_CATEGORIES ||--o{ CATEGORY_FORM_VERSIONS : versions
    CATEGORY_FORM_VERSIONS ||--o{ TICKETS : validates
    TICKETS ||--o{ TICKET_ASSIGNMENTS : assigns
    TECHNICIAN_PROFILES ||--o{ TICKET_ASSIGNMENTS : accepts
    TICKETS ||--o{ WORK_LOGS : records
    TICKETS ||--o{ TICKET_STATUS_HISTORY : transitions
    TICKETS ||--o{ TICKET_ATTACHMENTS : contains
    TICKETS ||..o{ TICKET_OUTBOX : notifies
    TICKETS ||..o{ TICKET_AUDIT_OUTBOX : audits
```

Ticket, phân công, nhật ký công việc, kiểm tra sức chứa và ghi outbox cùng thuộc miền giao dịch SQL của Ticket. Hai consumer ghi MongoDB sau commit. Tệp ảnh, bình luận MongoDB và dữ liệu thuộc service khác nằm ngoài giao dịch SQL đó. Xem [hợp đồng nội bộ](../../services/INTERNAL_REST.md) và [phạm vi audit](../../services/notification-service/AUDIT_SCOPE.md).

## Các điều kiện nghiệm thu

- Kiểm tra giới hạn cổng, quyền từng tài khoản database, API public health và xác thực qua Nginx. So sánh tài liệu OpenAPI trực tiếp trong network namespace của từng service với snapshot đã hiệu chỉnh có chủ đích trong `run_gateway.py`. Kiểm tra health tách riêng vì profile compose dùng Gateway thay cho monolith.
- Tạo người dùng và địa điểm qua API, tạo mẫu biểu và vùng phục vụ trong SQL của project thử nghiệm. Chạy bộ Postman bằng Newman 6.2.1. Playwright thực hiện thêm luồng đổi kỹ thuật viên, xem báo cáo, đọc thông báo, tải ảnh và xuất CSV.
- Dừng Catalog và Identity lần lượt. Kiểm tra 503 có ProblemDetail trên API cần dependency, 401 cho truy cập thiếu xác thực, xác nhận API hoạt động lại sau khi khởi động.
- Đối chiếu ba phiếu đã đóng, bốn ảnh với fixture và quyền chủ sở hữu, sự kiện outbox với từng document MongoDB, chín loại thao tác audit, offset Kafka qua hai lần lấy mẫu, lag bằng 0 và DLT trống. Ghi nhận kết quả CI sau khi workflow thực sự chạy trên GitHub.

## Đối soát baseline trước khi cân nhắc chuyển lưu lượng

Dừng mọi tiến trình ghi ở monolith và các service đích. Giữ SQL Server và MongoDB của `nexora-baseline` hoạt động. Cần file `.env` baseline và quyền đọc dữ liệu cục bộ. Chỉ dùng thư mục tệp đích thật hoặc bản sao đã phục hồi độc lập. Dùng đường dẫn dưới đây sau khi thay giá trị mẫu.

```powershell
python -m venv .data/accept-tools
.\.data\accept-tools\Scripts\python.exe -m pip install -r infrastructure/mongodb/requirements-notification.txt
.\.data\accept-tools\Scripts\python.exe -B tests/e2e/reconcile_baseline.py --offline --target-files 'D:\path\to\restored-uploads'
```

Mặc định script chỉ đọc. Nó so sánh 26 bảng hai chiều theo cột nguồn, số hàng, mốc sequence, bộ đếm IDENTITY, kích thước và SHA-256 của tệp, BSON bình luận, tham chiếu người dùng và phiếu, phân loại thông báo, audit và vùng cách ly. Cờ `--offline` xác nhận người vận hành đã dừng ghi. Mốc sequence đích phải cao hơn nguồn để tránh cấp lại số phiếu. Giữ thông báo thiếu tham chiếu trong vùng cách ly.

Nếu IDENTITY của bảng Ticket thấp hơn nguồn, lệnh kết thúc với mã khác 0. Dữ liệu hiện có thể khớp trong khi ID tiếp theo lại trùng với ID từng được cấp rồi xóa.

- Thêm `--rehearse-identity` để tạo bản sao SQL COPY_ONLY, phục hồi vào SQL Server không có mạng, chạy CHECKDB, nâng thử bộ đếm và kiểm tra số dòng. Kết quả vẫn chặn chuyển đổi nếu đích gốc còn lệch.
- Chỉ sau khi duyệt thay đổi metadata local, dùng `--align-ticket-identity` thay tùy chọn diễn tập. Lệnh tạo và kiểm tra bản sao mới, đối chiếu lại trước khi khóa các bảng đích trong một giao dịch, chỉ tăng bộ đếm đang thấp và kiểm tra lại dữ liệu. Không tự động hạ IDENTITY. Nếu gặp lỗi, giữ đóng ghi, kiểm tra bản sao SQL và đối chiếu trước khi quyết định khôi phục. Khi thành công, chạy lại chế độ chỉ đọc.

## Chuyển thử và quay lui

1. Chốt một bên duy nhất được ghi. Đóng ghi, lưu phiên bản mã, cấu hình và sao lưu cả SQL, MongoDB, Kafka và uploads theo [quy trình backup](../../infrastructure/docker/README.md). Bản sao của stack demo chỉ chứa dữ liệu của stack đó. Với baseline, cần sao lưu riêng các database nguồn và đích cùng tệp.
2. Khôi phục sang project riêng cùng bộ khóa. Đối chiếu dữ liệu, kiểm tra tài khoản theo vai trò, tệp và inbox. Với luồng Notification, thực hiện [diễn tập Gateway và kiểm tra dữ liệu phát sinh](../../services/notification-service/CUTOVER.md). Đợi outbox phát hết, không có lag hoặc DLT chưa xử lý.
3. Chỉ cân nhắc đổi route sau khi xác nhận đủ dữ liệu trên môi trường đích thực sự phục vụ người dùng. Không trỏ Gateway đang dùng dữ liệu cũ sang các volume demo trống. Nếu sai lệch, giữ đóng ghi và quay về cấu hình trước khi thử.
4. Nếu phía mới đã nhận ghi, lưu cả hai phía và đối soát phần chênh trên bản sao trước khi quay lui. Không tự động phát lại hoặc ghi đè dữ liệu. Giữ bản sao cũ cho tới khi xác nhận xong.

Phạm vi bài thực hành là môi trường cục bộ một broker. Chạy đạt E2E với dữ liệu tạo mới chưa đủ để xác nhận chuyển dữ liệu thật hoặc thay đổi route mặc định ngoài Compose.
