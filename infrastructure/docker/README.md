# Chạy Nexora bằng Docker Compose

Đây là môi trường demo MSS301 trên máy cá nhân. Project `nexora-stack` dùng volume mới và tài khoản riêng. File `compose.yaml` của baseline vẫn phục vụ việc đối soát monolith. Stack mới không tự sao chép dữ liệu cũ hay chuyển lưu lượng thật.

## Khởi động

Dùng Docker Desktop chạy Linux containers trên x86-64, Compose v2 có hỗ trợ `--wait`, Python 3.11+ và kết nối Internet cho lần build đầu. Chạy PowerShell tại thư mục gốc trong phiên không đặt sẵn biến môi trường của baseline. Biến trong shell ưu tiên hơn file env.

```powershell
python -B infrastructure/docker/create_env.py
docker compose --env-file .env.stack -f compose.stack.yaml up -d --build --wait --wait-timeout 600
docker compose --env-file .env.stack -f compose.stack.yaml ps -a
```

Bước đầu chỉ thực hiện một lần. Lưu bản riêng của `.env.stack` ở nơi an toàn. File chứa cả mật khẩu, khóa ký và ID cụm Kafka. Không tạo bộ khóa mới để mở volume cũ. Không chia sẻ đầu ra `docker compose config` hoặc `docker inspect` có giá trị bí mật. Trên máy ít RAM có thể đặt `$env:COMPOSE_PARALLEL_LIMIT = '2'` trước khi build.

Khi cần build trên Windows có JDK 21, Node.js 22 và npm, dùng một lệnh `.\infrastructure\docker\start-local.ps1`. Script tạo cấu hình nếu thiếu, đóng gói bằng Maven Wrapper, cài lại phụ thuộc frontend bằng npm ci, build Vite, chạy Compose với `BUILD_MODE=local` rồi kiểm tra API. Cả hai cách đóng gói đều bỏ qua unit test. Chạy riêng `.\mvnw.cmd verify` trong từng module Java và `npm.cmd test --prefix frontend` khi phát triển.

Mở [trang đăng nhập](http://localhost:5173/login) bằng `ADMIN_BOOTSTRAP_EMAIL` và `ADMIN_BOOTSTRAP_PASSWORD` trong `.env.stack`. Chỉ Identity bật profile demo để khởi tạo quản trị viên. Sau khi đổi mật khẩu, kiểm thử đăng nhập cần thông tin hiện hành. [Health công khai](http://127.0.0.1:8080/api/v1/public/health) xác nhận Gateway đang trả lời. Kiểm tra toàn bộ qua `ps -a` và các lệnh bên dưới.

- Chín container phải healthy. Ba tác vụ sql-init, mongo-init, kafka-init phải kết thúc với mã 0. Nếu thiếu RAM hoặc tải image chậm, xem trạng thái rồi chạy lại lệnh up khi đã xử lý nguyên nhân.
- Chỉ Nginx và Gateway công bố cổng loopback. Nếu cổng bận, đặt `WEB_PORT` và `GATEWAY_PORT` trong `.env.stack` rồi chạy lại up. Dùng đúng cổng web khi đăng nhập.
- Nginx chuyển /api/ đến Gateway. Các service gọi nhau bằng DNS Compose trên mạng nội bộ. Profile compose tắt route dự phòng sang monolith cho API nghiệp vụ. Cấu hình mặc định ngoài stack vẫn giữ route cũ.
- Identity, Catalog và Ticket dùng ba database SQL Server, mỗi tài khoản có quyền db_owner trong database của mình để chạy Flyway. Ticket và Notification dùng hai database MongoDB với quyền readWrite riêng. Ticket ghi tệp vào /uploads.
- Kafka KRaft một broker, bốn topic gồm hai luồng sự kiện và hai DLT, mỗi topic ba partition. Outbox và consumer Notification, Audit được bật. Đây là cấu hình demo, không có dự phòng broker.

## Kiểm tra

```powershell
python -B tests/e2e/verify_stack.py
# Khi tạm dừng ghi nghiệp vụ nhưng consumer vẫn hoạt động
python -B tests/e2e/verify_stack.py --kafka
# Cần Chrome và Node.js
npm.cmd ci --prefix tests/e2e
node tests/e2e/stack-login.mjs
```

Kiểm tra API dùng tài khoản demo, gọi bốn service, kiểm tra 401, chặn /internal/ và thử truy cập chéo database. Tùy chọn Kafka so sánh outbox với offset, lag và DLT. Kiểm tra trình duyệt đăng nhập qua cả localhost và 127.0.0.1. Không chạy kiểm tra với thông tin đăng nhập của hệ thống thật.

## Sao lưu và khôi phục

Tạm dừng các thao tác ghi, kiểm tra Kafka, lưu phiên bản mã và giữ riêng file env tương ứng. Dừng đúng project rồi sao lưu trên Docker cục bộ. Không dùng down -v.

```powershell
docker compose --env-file .env.stack -f compose.stack.yaml stop
python -B infrastructure/docker/stack_backup.py
```

Script in ra đường dẫn trong `.data/backups/stack`. Chỉ sử dụng thư mục có manifest hoàn tất. Năm tệp tar.gz chứa dữ liệu SQL, MongoDB, cấu hình MongoDB, Kafka và uploads. Bản sao chưa mã hóa, cần bảo vệ như dữ liệu gốc. Không khởi động hay thay đổi volume trong lúc sao lưu. Nếu bị buộc dừng, khởi động lại, kiểm tra trạng thái các database và dừng sạch trước khi thử lại.

Dùng bản sao tin cậy cùng phiên bản image và cấu hình. Giữ project gốc dừng để tránh trùng cổng. Thay đường dẫn mẫu bằng kết quả thật. Script kiểm SHA-256 trước khi tạo volume và đối chiếu nội dung sau giải nén. Mỗi lần khôi phục cần một tên project mới. Nếu bị gián đoạn, giữ nguyên bản gốc và chọn tên mới khi thử lại.

```powershell
python -B infrastructure/docker/stack_backup.py --restore ".data/backups/stack/<timestamp>" --project nexora-stack-recovery
# Chỉ tiếp tục nếu script thành công
$env:COMPOSE_PROJECT_NAME = 'nexora-stack-recovery'
docker compose --env-file .env.stack -f compose.stack.yaml up -d --build --wait --wait-timeout 600
python -B tests/e2e/verify_stack.py --kafka
node tests/e2e/stack-login.mjs
```

Đối chiếu thêm các ticket và file đã biết trước khi cho phép ghi. Để kết thúc diễn tập, dừng bản sao rồi quay về project ban đầu trong cùng phiên PowerShell.

```powershell
docker compose --env-file .env.stack -f compose.stack.yaml stop
Remove-Item Env:COMPOSE_PROJECT_NAME
docker compose --env-file .env.stack -f compose.stack.yaml up -d --no-build --wait --wait-timeout 600
python -B tests/e2e/verify_stack.py
```

Hai bộ volume độc lập. Dữ liệu ghi trong lúc diễn tập không tự đồng bộ ngược. Khi cần quay lại baseline, dừng stack mới rồi dùng quy trình baseline cùng file env và volume ban đầu.
