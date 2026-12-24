# Kế hoạch chuyển Nexora sang Microservices

> **Thiết kế đã được chủ dự án xác nhận ngày 20/12/2026.** Dự án đang ở giai đoạn 10. Stack Docker độc lập dùng bốn service nghiệp vụ. Các route mặc định ngoài stack vẫn dùng monolith. Việc chuyển thật cần phối hợp với Ticket Operations để duy trì tính nhất quán khi ghi dữ liệu. Các rủi ro giao dịch liên service ở mục 8 được chấp nhận theo phương án đề xuất.

## 1. Căn cứ khảo sát và baseline

- Working tree sạch trước khi khảo sát. Ứng dụng hiện tại là **một** Spring Boot 3.5.16 / Java 21 trong `backend/`, React 19 / Vite trong `frontend/`; SQL Server 2022 và MongoDB 8 chạy bằng `compose.yaml`. Chưa có Dockerfile, Kafka, gateway hoặc outbox. `compose.yaml` mới chạy database, backend và frontend chạy ngoài Docker. Xem `backend/pom.xml`, `backend/src/main/resources/application.yml`, `frontend/package.json`, `frontend/vite.config.js`.
- Module nguồn: `auth` + `user` (tài khoản, role, kỹ thuật viên); `location` + `asset` (campus, thiết bị); `category` + `sla` (biểu mẫu động, ưu tiên, SLA); `ticket` (phiếu, phân công, work log, tệp); `dashboard` + `report` (truy vấn ticket); `notification` + `audit` (MongoDB); `common` + `config` (bảo mật, lỗi, phân trang, file storage). Các controller trả DTO, không trả JPA entity trực tiếp.
- Flyway V1–V15 trong `backend/src/main/resources/db/migration/`: V1 user/role; V2 location/equipment/asset; V3 category/form; V4 ticket và bảng phụ; V5 seed hỗn hợp; V6 profile/skill/SLA, hỗ trợ ERD và FK xuyên module; V7 seed skill/SLA; V8 xóa bảng document SQL **chỉ sau khi** backfill Mongo được xác nhận; V9–V15 sửa form, sequence, ticket, dữ liệu. `infrastructure/sqlserver/nexora_full_schema.sql` là bản schema tổng hợp, cần đối chiếu với Flyway thay vì coi là migration mới. `LegacyDocumentBackfillRunner` chỉ dùng cho dữ liệu trước V8.
- Bảo mật: BCrypt; `POST /api/v1/auth/login` cấp JWT HS256 8 giờ (`sub` là user ID, `roles` là danh sách role); `/auth/me` đọc lại user + role + trạng thái ACTIVE từ SQL. `SecurityConfig` xác thực JWT và `@PreAuthorize`/service kiểm tra role; `GlobalExceptionHandler` dùng RFC 7807 ProblemDetail với các `type`, `fieldErrors`, mã 400/401/403/404/409/413/415/422. Chỉ login, public health, actuator health, Swagger và OPTIONS được mở.
- Frontend dùng một Axios `baseURL=/api/v1`, Bearer token từ `sessionStorage`, xóa session khi 401; Vite proxy `/api` sang `localhost:8080`. Có 13 file API client theo feature. Giữ gateway ở cổng 8080 và cùng prefix để không sửa luồng frontend. `frontend/src/shared/config/demoScope.js` đánh dấu reject/cancel/unassign/reopen/forceClose/comments/feedback chưa bật; không coi các bảng hoặc service nội bộ liên quan là API đã triển khai.
- Phạm vi kiểm thử hiện có: `backend/src/test` có test unit, MVC, H2, Testcontainers SQL Server/MongoDB; `tests/postman` có bộ regression ticket; `.github/workflows/ci.yml` chạy backend verify với `RUN_SQLSERVER_IT=true` và frontend lint/test/build. Baseline khảo sát ban đầu: `backend/.\mvnw.cmd verify -q` **pass** (1133 lượt test, 0 lỗi, 0 fail, 155 skipped); `npm run lint`, `npm run test -- --maxWorkers=2` (**81 file/653 test pass**) và `npm run build` pass; `docker compose --env-file .env.example config --quiet` pass. Sau khi Docker daemon hoạt động, môi trường baseline Compose riêng (`nexora-baseline`) đã chạy SQL Server/MongoDB healthy, monolith healthy, OpenAPI đã lưu ở `tests/contracts/openapi-monolith.json` (55 path, 63 operation), Postman CLI chạy **59 request/114 assertion, 0 fail**. Test backfill với SQL/Mongo thật pass sau khi vô hiệu hóa kiểm tra JPA schema V15 trong test cố ý dừng Flyway ở V7. Lượt `verify` opt-in toàn bộ bị dừng vì Testcontainers giữ nhiều SQL container cùng lúc gần giới hạn RAM; các test tích hợp cốt lõi đang được chạy theo nhóm nhỏ. Cổng host local SQL/Mongo phải đổi sang 14333/27018 vì cổng 1433/27017 đã có service cài sẵn trên máy; cổng trong container không đổi.

### Quan hệ nghiệp vụ đang phụ thuộc một database

| Luồng | Mã hiện tại và transaction | Ràng buộc phải giữ |
| --- | --- | --- |
| Tạo ticket | `TicketCreateService`, `TicketSubmissionValidator`: trong một `@Transactional`, khóa category/form/location/asset, kiểm tra policy và biểu mẫu, lưu ticket, dynamic values, attachment metadata; file local được dọn khi SQL rollback. | Form đang publish, location/asset hợp lệ, số ticket duy nhất, trường động và file hợp lệ, rollback nhất quán trong Ticket DB. |
| Phân công/điều chuyển | `TicketAssignmentService` + `TechnicianEligibilityService`: khóa ticket rồi technician profile, kiểm tra ACTIVE/role, availability, skill, service area, số assignment đang hoạt động; chỉ một assignment active/ticket và dùng `@Version`. | Profile, skill, service area và capacity phải ở **cùng Ticket Operations DB** với assignment; giữ thứ tự khóa, filtered unique index, version và mã lỗi. |
| Tiến độ | review → assign/reassign → start → work log → resolve → close trong `TicketWorkflowContract`/`TicketAssignmentService`; resolve cần work log, kết thúc assignment và giải phóng capacity trong một transaction. | Ticket, Assignment, Work Log, status history và capacity cùng service; giữ quyền requester/technician/manager/admin và visibility 404. |
| Đọc/báo cáo | `TicketReadService`, `TicketResponseMapper`, `TicketDashboardSummaryQuery`, `TicketReportService` join `Ticket` với `AppUser`, `Category`, `Location`, `Asset`; báo cáo CSV có giới hạn 10.000 dòng và múi giờ Asia/Bangkok. | Dữ liệu ticket thống kê cục bộ; tên user/catalog trong response phải tương thích DTO và các bộ lọc/pagination hiện tại. |
| Notification/audit | `TicketNotificationEventListener` và `AfterCommitAuditEventListener` ghi Mongo **sau commit**; notification retry 3 lần và unique `eventKey`. Không thấy nơi phát `AuditEventRequested` trong `src/main/java`. | Listener hiện tại có thể mất sự kiện sau khi SQL commit; cần outbox bền vững. Không tuyên bố audit của mọi mutation đã hoạt động khi source chưa chứng minh. |

## 2. Đích kiến trúc và quyền sở hữu

```mermaid
flowchart LR
    F[React SPA] --> G[API Gateway :8080]
    G --> I[Identity Service]
    G --> C[Campus Catalog Service]
    G --> T[Ticket Operations Service]
    G --> N[Notification Service]
    T -->|REST: user hiện hành| I
    T -->|REST: location/asset| C
    C -->|REST: user hiện hành| I
    N -->|REST: user hiện hành khi đọc| I
    T -->|outbox -> Kafka| K[(Kafka)]
    I -->|outbox -> Kafka nếu có audit| K
    C -->|outbox -> Kafka nếu có audit| K
    K --> N
    I --> DI[(SQL: nexora_identity)]
    C --> DC[(SQL: nexora_catalog)]
    T --> DT[(SQL: nexora_ticket)]
    T --> MT[(Mongo: nexora_ticket)]
    N --> MN[(Mongo: nexora_notification)]
```

Mỗi thư mục `services/{api-gateway,identity-service,campus-catalog-service,ticket-operations-service,notification-service}` sẽ có `pom.xml`, `src/`, `application.yml`, Dockerfile và test riêng; build/run độc lập bằng Maven wrapper/JDK 21. Tạo service cùng lúc với phần nghiệp vụ thật ở giai đoạn tương ứng, tránh skeleton giả. Có thể thêm parent BOM chỉ để quản lý phiên bản, nhưng **không** buộc build tổng mới chạy được service riêng. Giữ `backend/` làm mốc so sánh và phương án rollback cho tới khi cutover qua test. Không tạo JPA entity hoặc repository chia sẻ; chỉ chia sẻ contract thuần (nếu thật cần) qua OpenAPI/schema versioned, hoặc sao chép DTO nhỏ có test contract. Không thêm Eureka/Config Server.

| Service | Sở hữu dữ liệu | API công khai qua gateway | Dependency đồng bộ |
| --- | --- | --- | --- |
| API Gateway | Không có DB | Giữ nguyên mọi `/api/v1/**`, `/api/v1/public/health`; route, CORS, xác thực chữ ký JWT, xử lý 401/403/503 nhất quán, giới hạn upload hiện tại. Không chứa nghiệp vụ. | Identity/Catalog/Ticket/Notification qua Docker DNS. |
| Identity | `app_users`, `roles`, `user_roles`, password hash; bootstrap admin. | `/auth/login`, `/auth/me`, `/admin/users/**`. | Không đọc DB service khác. Cấp API nội bộ tra cứu user, trạng thái, role, tên theo ID/batch. |
| Campus Catalog | `locations`, `equipment_types`, `assets`, `asset_status_history`. `changed_by`, `ticket_id` trong history là ID tham chiếu ngoài DB. | `/locations/**`, `/admin/locations/**`, `/equipment-types`, `/admin/equipment-types/**`, `/assets/**`. | Identity cho actor; API nội bộ xác thực location/asset và tra cứu batch cho Ticket. |
| Ticket Operations | `incident_categories`, `category_form_versions`, `field_definitions`, `field_options`, `sla_policies`, `skills`, `technician_profiles`, `technician_skills`, `technician_service_areas`, `tickets`, `ticket_field_values`, `ticket_assignments`, `ticket_status_history`, `work_logs`, `ticket_attachments`, `ticket_feedback`, `ticket_accuracy_reviews`, `violation_cases`, `violation_appeals`, `ticket_number_sequence`, outbox; Mongo `ticket_comments`; volume file attachment. Các bảng feedback/violation và comments chưa có API public đang bật nhưng dữ liệu phải được bảo toàn. | `/categories/**`, `/admin/categories/**`, `/admin/form-versions/**`, `/admin/skills`, `/skills`, `/sla-policies`, `/technicians/**` (profile/skill/area/list), `/technicians/me/assigned-tickets`, `/tickets/**`, `/dashboard/summary`, `/reports/tickets/**`. | Identity cho actor/user và role hiện hành; Catalog cho location/asset. |
| Notification | Mongo `notifications`, `audit_events`; consumer dedupe/inbox nếu cần. | `/notifications/**` (list/unread-count/mark-read). Chưa có public audit endpoint nên không tạo mới. | Identity để kiểm tra user hiện hành trên API; Kafka để nhận sự kiện. Ticket ID trong document chỉ là ID tham chiếu. |

`technician_profiles` hiện nằm dưới package `user` nhưng `max_active_tickets`, availability, skills, service areas và assignment dùng chung transaction. Vì vậy chuyển **dữ liệu profile vận hành** sang Ticket Operations; Identity chỉ giữ user/role. `skills` cũng phải ở Ticket Operations vì form mặc định, điều kiện phân công và profile cùng dùng skill ID. `sla_policies` và category ở Ticket Operations để giữ publish form/tạo ticket nhất quán. Prefix `/technicians` không quyết định chủ dữ liệu; gateway route chính xác `/technicians/me/assigned-tickets` cùng các endpoint profile về Ticket Operations.

## 3. Hợp đồng API và giao tiếp

### Public contract phải giữ

Giữ HTTP method, path, status, query, JSON shape, `Location` header, CSV, multipart part `ticket`, `files`, `version`, `ProblemDetail.type`/`fieldErrors` theo controller/DTO và `tests/postman`. Bảng sau là **nhóm route**, endpoint chi tiết lấy trực tiếp từ controller hiện tại và được khóa bằng contract test trước khi tách.

| Gateway route | Chủ sở hữu | Điểm cần regression |
| --- | --- | --- |
| `/api/v1/auth/**`, `/api/v1/admin/users/**` | Identity | Login, `/me` đọc vai trò ACTIVE mới nhất, khóa user, quyền ADMIN. |
| `/api/v1/locations/**`, `/api/v1/admin/locations/**`, `/api/v1/equipment-types`, `/api/v1/admin/equipment-types/**`, `/api/v1/assets/**` | Catalog | Hierarchy, eligible-assets, status history, version conflict. |
| `/api/v1/categories/**`, `/api/v1/admin/categories/**`, `/api/v1/admin/form-versions/**`, `/api/v1/admin/skills`, `/api/v1/skills`, `/api/v1/sla-policies` | Ticket | Published form, draft/publish/archive, skill và SLA. |
| `/api/v1/technicians/**`, `/api/v1/tickets/**`, `/api/v1/dashboard/summary`, `/api/v1/reports/tickets/**` | Ticket | Scope theo role, capacity, workflow, file upload/download, pagination và CSV. |
| `/api/v1/notifications/**` | Notification | Chỉ owner được đọc/mark-read, mark-read idempotent. |

- Gateway xác thực HS256 + expiry cho protected routes, loại bỏ header định danh do client tự gửi, chuyển Bearer token cho backend; backend xác thực lại chữ ký. Để giữ hành vi `/auth/me` và thay đổi role/status có hiệu lực ngay, backend **phải** gọi Identity API nội bộ để lấy trạng thái ACTIVE và role hiện hành trước khi quyết định quyền/visibility; không dùng `roles` trong JWT như nguồn quyền cuối cùng. Identity tự kiểm tra DB. Lỗi Identity/timeout: fail closed với 503 ProblemDetail, không biến thành 401 và không trả dữ liệu khi chưa xác thực được trạng thái. Route public không gọi Identity. CORS tập trung tại gateway, chỉ expose gateway ra host; các service không tin header client.
- Internal REST versioned, chỉ trên network nội bộ và có service credential từ environment/secret: `Identity GET /internal/v1/users/{id}` và `POST /internal/v1/users/resolve-batch` (ID, ACTIVE, role, display name, version); `Catalog POST /internal/v1/references/validate-ticket` (locationId, assetId, active/status, version, location của asset) và `POST /internal/v1/references/resolve-batch` (ID/code/name, location ancestry). Ticket tự kiểm tra asset policy vì category thuộc Ticket Operations. Xem [hợp đồng và giới hạn thực tế của các endpoint đã triển khai](services/INTERNAL_REST.md). Cấu hình timeout hữu hạn, retry giới hạn chỉ cho GET/validation idempotent, backoff; không retry `POST /tickets`, assign hoặc upload mù vì hiện tại không có idempotency key. Trả 503 khi dependency không đáp ứng; map 404/422/409 nghiệp vụ về đúng contract hiện tại.
- Gateway không ghi DB hoặc gọi SQL/Mongo của service. `SqlReferenceValidator` hiện query `dbo.app_users`/`dbo.tickets` trực tiếp: thay bằng kiểm tra REST đúng service sở hữu hoặc kiểm tra ID trong consumer event đã được producer xác thực. Batch lookup cho list/report để tránh N+1; field `locationId`/`userId` là ID vô hướng, không phải JPA relation xuyên DB.
- Mọi frontend client tiếp tục gọi `/api/v1` tại port 8080. Đối chiếu riêng path `/technicians/me` với `/technicians/me/assigned-tickets`, `/locations/{id}/eligible-assets`, endpoint upload và các response `PageResponse`, `TicketDetailResponse`, `TechnicianProfileResponse` vì hiện có join nhiều module.

### Kafka và tính bền vững

- Ticket ghi outbox row cùng transaction khi assign/resolve thành công; event lấy từ `TicketAssignedNotificationEvent` và `TicketResolvedNotificationEvent` hiện có. Outbox có `event_id`, `event_type`, `aggregate_id`, `payload_version`, payload, `created_at`, trạng thái/lần thử. Publisher nền gửi Kafka **sau commit**, đánh dấu đã phát; crash giữa publish và mark có thể phát trùng, nên consumer Notification lưu idempotently với unique `eventKey`/`event_id`. Khóa partition theo ticket ID để giữ thứ tự của cùng ticket. Không thay business response bằng Kafka acknowledgement.
- Audit giữ schema Mongo `audit_events` và listener của monolith. NEX-015 dùng outbox riêng cho 9 thao tác Ticket đã duyệt. Notification nhận sự kiện v1 từ topic audit riêng. Các service khác không được ghi trực tiếp database của Notification. Xem [phạm vi và quy trình khôi phục](services/notification-service/AUDIT_SCOPE.md).
- Publisher retry với backoff, trạng thái lỗi và cảnh báo khi backlog; consumer retry có giới hạn rồi dead-letter topic, không bỏ lỗi bằng log đơn thuần. Test crash sau DB commit, Kafka outage, duplicate, replay, out-of-order cùng key. Chỉ xóa listener Mongo trực tiếp sau khi outbox/consumer đạt parity.

## 4. Database per Service và di chuyển dữ liệu

Một SQL Server instance được phép dùng, nhưng tạo `nexora_identity`, `nexora_catalog`, `nexora_ticket` và login riêng chỉ có quyền trên database của mình; không dùng `sa` cho runtime. Mongo cùng instance với database/user riêng `nexora_ticket` (comments) và `nexora_notification` (notifications + audit). Không có credential dùng chung giữa các app. Gateway không có DB. Flyway history riêng trên từng SQL DB; tạo migration **mới theo service** từ trạng thái cuối V15, giữ nguyên file V1–V15 của monolith vì checksum và lịch sử triển khai. Không chạy nguyên V5/V6/V8/V14 vào DB con vì chúng trộn nhiều domain, FK xuyên service và backfill phá dữ liệu.

1. Sao lưu SQL (bao gồm `flyway_schema_history`, sequence, identity seed), Mongo collections/index, volume attachment; xác minh version Flyway thực tế (V15 nếu đã áp dụng toàn bộ migration) và ghi checksum/bản ghi của từng bảng. Với database còn trước V8, chạy quy trình backfill đã có qua Flyway target 7 rồi xác minh V8 **trước** khi chia; không mặc nhiên xóa bảng legacy. Lập manifest ID và file `storage_key` cho attachment.
2. Tạo schema đích theo chủ sở hữu ở mục 2, giữ PK/ID hiện có (`IDENTITY_INSERT` khi import), unique/index/check/FK **nội bộ**; chuyển FK ngoài DB (reporter/actor/location/asset, profile user, service area location, asset history ticket) thành ID vô hướng. Giữ các bảng hỗ trợ chưa có API để không mất dữ liệu. Sequence ticket mới phải bắt đầu lớn hơn số đã dùng; SQL identity seeds cũng vậy.
3. Copy theo thứ tự Identity → Catalog → Ticket SQL → Mongo documents → file attachment; với ticket trước hết category/form/skill/SLA/profile, sau đó tickets/children. `ticket_comments` sang Mongo Ticket; `notifications` và `audit_events` sang Mongo Notification bằng upsert giữ `_id`, `legacySqlId`, timestamp, `eventKey`, `readAt`. Tạo unique/index tương đương. Không đọc Mongo database của service khác trong runtime.
4. Đối soát theo bảng: count + checksum/keyset, mọi FK nội bộ, mọi ID ngoài DB bằng batch API/manifest, số ticket, status/version/history/assignment/work log, capacity, SLA, Mongo read/unread, attachment hash và quyền truy cập file. Chạy seed/demo script trên hệ mới qua gateway để xác nhận hợp đồng. Không dùng `nexora_full_schema.sql` đè lên dữ liệu production.
5. Cutover có cửa sổ đóng ghi: dừng writes monolith, lấy incremental delta và đối soát lại, chuyển gateway sang services mới, chạy smoke + Postman + frontend; giữ backup và monolith read-only. Nếu fail, dừng writes hệ mới, khôi phục route và dữ liệu theo backup/delta đã ghi. Không ghi song song vào hai hệ khi chưa có cơ chế reconciliation chứng minh được. Chỉ xóa DB/code cũ ở một thay đổi riêng sau khi hệ mới chạy ổn và được duyệt.

## 5. Trình tự thực hiện và cổng nghiệm thu từng giai đoạn

Mỗi giai đoạn phải có `mvn verify` của service mới/chịu ảnh hưởng, chạy service và smoke HTTP/DB thực tương ứng, contract test qua gateway nếu route đã mở; không chuyển giai đoạn khi gate fail. `npm run lint`, `npm run test`, `npm run build` chạy khi contract/frontend chịu ảnh hưởng. CI phải bật test SQL Server, MongoDB và Kafka bằng Testcontainers ở các giai đoạn tương ứng; test skipped không tính là pass cho cổng tích hợp.

| Giai đoạn | Công việc và sản phẩm kiểm tra | Gate trước bước sau |
| --- | --- | --- |
| **1. Phân tích hiện tại** | Tài liệu này: inventory source, luồng, DB, bảo mật, frontend, baseline. | Baseline đã kiểm tra như mục 1; Docker integration còn chờ daemon. |
| **2. Thiết kế/contract** | Snapshot OpenAPI + DTO/ProblemDetail và Postman từ monolith; chốt owner, internal REST/event schema, ma trận quyền, migration/cutover checklist. DDL chi tiết được cụ thể hóa và test khi tạo DB ở giai đoạn 4–7. | Monolith chạy với SQL/Mongo thật; OpenAPI 55 path/63 operation, Postman 59 request/114 assertion không lỗi; backfill, Mongo, SQL migration, ticket workflow integration test 79/79 pass. Đã đạt. |
| **3. Project + Gateway** | Tạo gateway độc lập và quy ước thư mục/service; các app nghiệp vụ được tạo cùng mã thật ở giai đoạn 4–7. Gateway route monolith trước, CORS/JWT/health; giữ port 8080. | Gateway `mvn verify` pass, chạy port 8080 với monolith port 8081; health/login/protected/OPTIONS và Postman multipart/workflow 59 request/114 assertion, 0 fail. Đã đạt. |
| **4. Identity** | Auth, user/role, bootstrap, SQL riêng, snapshot dữ liệu và internal resolve API đã triển khai. Route auth/user mở cùng Ticket ở cutover để tạo/khóa technician profile đúng contract. | `mvn verify`, SQL Flyway, 6 user/6 role assignment đối chiếu; login, `/me`, list user và OpenAPI paths khớp monolith; role/status đổi có hiệu lực ngay. Đã kiểm tra route Gateway và luồng tích hợp ở NEX-009. |
| **5. Campus Catalog** | Location/equipment/asset/history, SQL riêng, snapshot dữ liệu và internal validation/batch API đã triển khai; user FK thay bằng ID. Route mở cùng Ticket ở cutover. | `mvn verify`, SQL Flyway, 5 location/2 type/2 asset/0 history đối chiếu; 5 endpoint đọc khớp JSON, write/history/actor và role/status freshness pass. Đã kiểm tra route Gateway và luồng tích hợp ở NEX-009. |
| **6. Ticket Operations** | Category/form/SLA/skill và technician profile/skill/service area đã chạy trong `ticket-service` với SQL riêng. V5–V6 tạo schema ticket/assignment/work log/attachment/feedback/violation; script snapshot đã copy và đối chiếu hai chiều 6 ticket, 6 assignment, 36 history, 6 work log, 6 attachment, giữ ID và tăng sequence. API tạo, danh sách/chi tiết, review/assign/reassign/start/work log/resolve/close, danh sách kỹ thuật viên phù hợp và công việc đang được giao đã dùng ID vô hướng cho user/location/asset, tra cứu Identity/Catalog qua REST batch. V7 tạo outbox giao dịch cho assign/resolve. Đã chuyển API đọc ảnh và tải ảnh kết quả công việc lên Ticket. Dashboard Summary đã dùng chung điều kiện hiển thị với danh sách ticket và tổng hợp từ SQL Ticket. Báo cáo theo kỳ và xuất CSV đã chạy trên Ticket. Đã tách `ticket_comments` sang MongoDB riêng của Ticket và kiểm thử di chuyển dữ liệu. Đã bổ sung Outbox Publisher cho Kafka ở NEX-011. | 7 endpoint tham chiếu và 3 endpoint `/technicians` khớp JSON monolith. Tạo ticket trả 201, ghi dynamic value và SUBMIT history cùng transaction; location sai trả 404. Danh sách 9 tổ hợp role/query và chi tiết 18 tổ hợp role/ticket khớp JSON từng byte với monolith. `eligible-technicians` khớp trên 6 ticket với các bộ lọc/phân trang đã thử; `assigned-tickets` khớp các query và lỗi đã thử trên dữ liệu gốc. Ticket mới phân công đã được kiểm tra riêng trên service mới. Luồng create→review→assign→start→work log→resolve→close, reassign và đồng thời hai assign khi capacity=1 đã chạy trên SQL thật; outbox ghi cùng transaction và dữ liệu thử đã dọn. `mvn verify` pass, Ticket SQL login không mở được Identity/Catalog DB. Đã tự động kiểm thử tranh chấp, rollback và phát hành biểu mẫu đồng thời với tạo ticket. Đã kiểm tra quyền truy cập chéo trên các API ticket. Đã kiểm tra định tuyến Gateway, Postman và luồng frontend trên Chrome. Đã chuẩn hóa OpenAPI và đối chiếu 59 thao tác trên ba service ở NEX-010. |
| **7. Notification + Kafka** | Đã có hộp thư, migration dữ liệu và hai luồng Kafka riêng cho thông báo và audit Ticket. | Ticket local đã lên V9. Đã kiểm tra retry, phát lại, lỗi hạ tầng và [diễn tập chuyển route, đồng bộ lần đọc đầu tiên và rollback](services/notification-service/CUTOVER.md). Kafka tạm đạt kiểm tra khi đóng ghi. Trước khi chuyển thật cần đối soát lại trên đúng môi trường đích. |
| **8. Giao tiếp service** | Đã bổ sung [xác thực nội bộ, timeout, retry giới hạn và tra cứu theo lô](services/INTERNAL_REST.md). Gateway không định tuyến API nội bộ. | Contract producer/consumer, 401/403/404/409/422/503; không cross DB query/JPA entity; không N+1 nghiêm trọng. |
| **9. Docker Compose** | [Stack độc lập](infrastructure/docker/README.md) với Dockerfile dùng chung cho Java, frontend Nginx, SQL init 3 DB/logins, Mongo users/DB, Kafka, volumes, mạng nội bộ và healthcheck. | Tạo .env.stack một lần rồi chạy `docker compose --env-file .env.stack -f compose.stack.yaml up -d --build --wait --wait-timeout 600`. Chỉ Gateway và frontend mở cổng loopback. Kiểm tra lưu dữ liệu sau khi tạo lại container và khôi phục sang project mới. |
| **10. E2E, cutover, tài liệu** | Đối soát dữ liệu, Postman regression, frontend flow reporter→manager→technician→requester, CI tích hợp, README/ERD/runbook/rollback. | Tất cả service build/run/test độc lập, không skipped test bắt buộc, API parity, dữ liệu đủ, backup/restore đã thử; chỉ lúc đó mới báo hoàn tất. |

### Kiểm tra ảnh đính kèm ở giai đoạn 6

- [NEX-001](https://github.com/TuanThanh-dev19/Nexora-Microservices/issues/1) đã đối chiếu 37 trường hợp tải ảnh xuống với monolith. Cả 18 lượt tải hợp lệ trên 6 ảnh gốc đều khớp nội dung và các header đã kiểm tra. Khi chạy từ `services/ticket-service`, biến `TICKET_FILE_STORAGE_ROOT` mặc định trỏ đến `../../.data/uploads`.
- [NEX-002](https://github.com/TuanThanh-dev19/Nexora-Microservices/issues/2) đã kiểm tra `POST /api/v1/tickets/{ticketId}/attachments` qua HTTP với Identity thật và SQL Server tạm. Hai ảnh tải lên trả 201 và đọc lại khớp từng byte. File 5 MiB được chấp nhận, thêm một byte trả 413. Các yêu cầu thiếu xác thực, sai quyền và sai dữ liệu lần lượt trả 401, 403 và 400.
- Để chạy lại bộ tích hợp từ `services/ticket-service`, bật Docker, đặt `RUN_SQLSERVER_IT=true` và chạy `./mvnw verify` hoặc `.\mvnw.cmd verify` trên Windows. Bộ test dùng Testcontainers, thư mục tạm và Identity giả lập để kiểm tra quyền, dữ liệu trả về, khóa ticket và rollback khi ghi SQL hoặc file thất bại. Lần chạy local có 37 test đạt, gồm 5 test tích hợp, không có test bị bỏ qua.

### Dashboard Summary ở giai đoạn 6

[NEX-003](https://github.com/TuanThanh-dev19/Nexora-Microservices/issues/3) chuyển `GET /api/v1/dashboard/summary` sang Ticket Service. Bộ lọc xác thực lấy tài khoản và vai trò hiện hành từ Identity. Một truy vấn SQL tổng hợp ticket theo phạm vi của người xem. Người báo thấy ticket của mình, kỹ thuật viên thấy cả phân công hiện tại và trước đây, Manager và Admin thấy toàn bộ. Ticket thuộc nhiều phạm vi chỉ được đếm một lần.

- `openTickets` gồm SUBMITTED, UNDER_REVIEW, ASSIGNED, IN_PROGRESS và REOPENED. `inProgressTickets` chỉ gồm IN_PROGRESS. `slaAtRiskTickets` đếm ticket mở đã quá hạn hoặc đến hạn trong hai giờ tới, bao gồm đúng mốc hai giờ.
- `resolvedThisWeek` dựa vào `resolvedAt`, kể cả ticket đã đóng. Tuần tính từ 00:00 thứ Hai theo giờ Bangkok đến trước 00:00 thứ Hai tiếp theo. Các chỉ số dùng chung thời điểm `generatedAt` với múi giờ +07:00.
- Đối chiếu trực tiếp với monolith trên dữ liệu gốc có các chỉ số bằng 0. Cả 6 phản hồi hợp lệ, 24 yêu cầu có tham số không hỗ trợ và 1 yêu cầu thiếu xác thực đều khớp. Kiểm tra riêng định dạng, múi giờ và độ mới của `generatedAt` vì hai API được gọi ở thời điểm khác nhau. Khi ngắt Identity, Ticket trả 503.
- Sáu tài khoản đăng nhập qua Identity thật đã nhận đúng số liệu trên SQL Server tạm có 4 ticket và lịch sử phân công lặp lại. Chạy bộ test Ticket với `RUN_SQLSERVER_IT=true` như trên cho kết quả 50/50, gồm 13 test Dashboard. Chưa chuyển route gateway.

### Báo cáo theo kỳ và xuất CSV ở giai đoạn 6

[NEX-004](https://github.com/TuanThanh-dev19/Nexora-Microservices/issues/4) chuyển `GET /api/v1/reports/tickets` và `GET /api/v1/reports/tickets/export` sang Ticket Service. Chỉ tài khoản đang hoạt động với vai trò Manager hoặc Admin hiện hành từ Identity được truy cập. Gateway chưa chuyển hai route này.

- Hai API lọc theo ngày tạo tại Asia/Bangkok, tối đa 92 ngày tính cả ngày đầu và ngày cuối, cùng `locationId` và `priority` nếu có. Thống kê tính trên toàn bộ kết quả. Ticket mở chỉ quá hạn khi `slaDueAt` sớm hơn `generatedAt`. Chi tiết và CSV cùng sắp xếp theo thời gian tạo giảm dần, rồi ID tăng dần.
- Ticket đọc danh mục từ SQL riêng và tra cứu theo lô qua Catalog và Identity. CSV chỉ cần địa điểm và người báo. File giữ tiêu đề tiếng Việt, UTF-8 BOM, CRLF và cách vô hiệu hóa công thức của monolith. Bộ kiểm thử SQL Server xác nhận xuất đủ 10.000 dòng dữ liệu và từ chối 10.001 dòng. API trả 422 khi vượt giới hạn.
- Đối chiếu HTTP trên dữ liệu gốc gồm 6 ticket cho kết quả khớp cả 43 trường hợp báo cáo và CSV cùng 6 lượt đọc danh sách ticket. So sánh nội dung CSV từng byte, kiểm tra riêng múi giờ của `generatedAt` và định dạng thời gian trong tên file. Khi lần lượt ngắt Catalog và Identity, cả hai API trả 503 với báo cáo có dữ liệu.

### Ticket Comments ở giai đoạn 6

[NEX-005](https://github.com/TuanThanh-dev19/Nexora-Microservices/issues/5) chuyển logic tạo và lưu bình luận nội bộ sang `nexora_ticket.ticket_comments` trên MongoDB 8. Ticket kiểm tra ticket trong SQL cục bộ và xác nhận tác giả qua Identity. Nội dung dài 1–2.000 ký tự, không được chỉ có khoảng trắng. Phạm vi mặc định là `PUBLIC`, lựa chọn còn lại là `INTERNAL`. Monolith chưa có API bình luận công khai nên Ticket giữ nguyên phạm vi nội bộ.

#### Chạy trên máy local

1. Chuẩn bị Python 3.11 trở lên, Docker Compose, file `.env` ở thư mục gốc và hai database SQL đã chuyển dữ liệu Identity và Ticket. MongoDB của monolith phải có collection `ticket_comments` sau bước backfill. Tạm dừng ghi bình luận ở cả hai phía trong khi di chuyển. Dừng cả thay đổi ID liên quan trong thời gian lấy danh sách đối chiếu.
2. Từ thư mục gốc chạy `python -B infrastructure/mongodb/migrate_ticket_comments.py`. Project Compose mặc định là `nexora-baseline`. Có thể dùng `--project` để chọn project khác. Công cụ lấy danh sách ID từ hai database SQL trong bước di chuyển ngoại tuyến. Tài khoản runtime của Ticket chỉ dùng SQL và MongoDB của Ticket. Công cụ tạo `TICKET_MONGO_URI` trong `.env` nếu chưa có. Giữ lại giá trị này cho lần chạy sau.
3. Kiểm tra thư mục `.data/backups/ticket-comments/<UTC>/` chứa bản sao `mongodump` của collection nguồn và của đích nếu đã tồn tại, kèm SHA-256. Công cụ kiểm tra gzip và chạy `mongorestore --dryRun` trước khi chép. Mỗi lần chạy chỉ chèn các ID còn thiếu, tối đa 500 bản ghi mỗi lô. Công cụ đối chiếu ID tham chiếu, nội dung bằng Extended JSON dạng canonical, số lượng và index. Nếu đích có bản ghi dư hoặc khác nguồn, dừng để đối soát thủ công. Không tự ghi đè hoặc xóa bình luận.
4. Khởi động Ticket từ `services/ticket-service` và kiểm tra `/actuator/health`. Local có 0 bình luận ở cả hai phía sau hai lần chạy, đủ index `_id_`, `idx_comment_ticket_time` và `uq_comment_legacy_sql_id` (unique, sparse). SQL và MongoDB đều báo UP. MongoDB từ chối tài khoản `nexora_ticket_app` đọc dữ liệu monolith và Notification.

#### Kiểm thử và khôi phục

- Bật `RUN_SQLSERVER_IT=true` và `RUN_MONGODB_IT=true`, chạy `./mvnw verify` hoặc `.\mvnw.cmd verify` trong Ticket Service. Chạy thêm `python -B infrastructure/mongodb/test_ticket_comments.py` từ thư mục gốc. Test dùng MongoDB tạm biệt lập, chép 3 bình luận rồi chạy lại không thêm bản ghi, bổ sung 501 bình luận để kiểm tra nhiều lô và xác nhận dữ liệu xung đột không bị ghi đè. Test cũng khôi phục bản sao vào database tạm rồi so sánh nội dung và index.
- Nếu đối soát thất bại, giữ nguyên nguồn, dừng ghi ở đích và tiếp tục dùng monolith. Kiểm tra SHA-256 trước khi khôi phục bằng `mongorestore --archive --gzip --nsFrom='<db>.ticket_comments' --nsTo='restored.ticket_comments'` với archive qua stdin, trên MongoDB tạm. So sánh dữ liệu và index trước khi quyết định xử lý bản ghi khác nhau. Nếu đích đã có thay đổi mới, bảo toàn phần chênh lệch trước khi đồng bộ lại.

### Giao dịch đồng thời và rollback ở giai đoạn 6

[NEX-006](https://github.com/TuanThanh-dev19/Nexora-Microservices/issues/6) bổ sung `TicketTransactionSqlServerIntegrationTest`. Testcontainers chạy SQL Server 2022 với schema Flyway của Ticket và thư mục ảnh tạm. Identity và Catalog được giả lập. Trong các ca tranh chấp, test giữ giao dịch đầu tiên cho tới khi `sys.dm_exec_requests` xác nhận phiên SQL thứ hai đang chờ khóa của phiên thứ nhất. Quyền quan sát hai phiên chỉ dùng trong container kiểm thử.

- Hai yêu cầu phân công cùng phiên bản chỉ tạo một phân công đang hiệu lực, một bản ghi lịch sử và một sự kiện outbox. Hai ticket tranh suất cuối của kỹ thuật viên cho một kết quả thành công và một lỗi `CAPACITY_REACHED`. Hai lần thêm work log cùng phiên bản chỉ lưu một dòng và tăng phiên bản một lần.
- Nếu phát hành biểu mẫu trước, yêu cầu tạo ticket dùng phiên bản cũ nhận lỗi 409 và không ghi ticket. Nếu tạo ticket trước, ticket và câu trả lời vẫn gắn với biểu mẫu cũ đã lưu trữ. Sau mỗi trường hợp chỉ còn một biểu mẫu được phát hành.
- Khi giao dịch phân công đầu tiên rollback, giao dịch chờ có thể dùng phiên bản ban đầu. Sự kiện còn lại xác định đúng kỹ thuật viên. Các lỗi ghi outbox, thay phân công, cập nhật phiên bản và tra cứu Identity sau khi flush đều được kiểm tra lại bằng truy vấn SQL sau khi giao dịch kết thúc.
- Hủy giao dịch xử lý xong ticket phải khôi phục phân công và số suất đã dùng, đồng thời loại bỏ sự kiện giải quyết. Hủy giao dịch tạo ticket phải dọn cả ticket, câu trả lời, lịch sử, metadata và tệp ảnh. Các kiểm tra outbox chỉ bao gồm giao dịch SQL, chưa kiểm tra phát sự kiện qua Kafka.

Chạy riêng 12 ca trong `services/ticket-service` với Docker và `RUN_SQLSERVER_IT=true` bằng `./mvnw -Dtest=TicketTransactionSqlServerIntegrationTest test`. Trên PowerShell dùng `.\mvnw.cmd "-Dtest=TicketTransactionSqlServerIntegrationTest" test`. Một số ca cố ý gây lỗi ràng buộc SQL trong container. Kiểm tra kết quả cuối cùng trong báo cáo Surefire.

### Quyền truy cập chéo giữa các ticket ở giai đoạn 6

[NEX-007](https://github.com/TuanThanh-dev19/Nexora-Microservices/issues/7) bổ sung 26 ca kiểm thử qua MockMvc với bộ lọc bảo mật, SQL Server 2022 trong Testcontainers và tệp ảnh tạm. Identity và Catalog được giả lập. Hai người báo có ticket khác nhau, kỹ thuật viên hiện tại và kỹ thuật viên đã bàn giao có phạm vi thao tác khác nhau.

- Danh sách, phân trang và bộ lọc chỉ tính ticket người xem được phép đọc. Chi tiết, work log và ảnh ngoài phạm vi trả cùng loại lỗi 404 và thông báo như tài nguyên không tồn tại. ID ảnh phải thuộc đúng ticket, kể cả khi người xem có quyền Admin.
- Kỹ thuật viên từng được phân công vẫn đọc được lịch sử nhưng ticket đã bàn giao không còn trong danh sách đang phụ trách. Ghi work log, bắt đầu và giải quyết ticket yêu cầu phân công hiện tại. Quyền đọc và vai trò Requester kết hợp vẫn không cho phép đóng ticket của người khác. Chỉ người báo có vai trò Requester được đóng ticket đã giải quyết.
- Kiểm tra các yêu cầu ghi bị từ chối bằng cách so sánh ticket, phân công, lịch sử, work log, metadata, outbox và danh sách tệp trước và sau yêu cầu. Kiểm tra cả quyền quản lý phân công và các thao tác hợp lệ để phát hiện trường hợp từ chối nhầm.
- Đối chiếu HTTP trực tiếp với monolith qua Identity và Catalog thật khớp 53/53 lượt đọc, gồm 21 phản hồi 200, 12 phản hồi 403 và 20 phản hồi 404. Cả 6 ticket local thuộc cùng một người báo. Các trường hợp hai người báo đều sở hữu ticket dùng dữ liệu SQL tạm. Chưa kiểm thử qua Gateway trong bước này.

Chạy riêng từ `services/ticket-service` với Docker và `RUN_SQLSERVER_IT=true` bằng `./mvnw -Dtest=TicketOwnershipSqlServerIntegrationTest test` hoặc `.\mvnw.cmd "-Dtest=TicketOwnershipSqlServerIntegrationTest" test` trên PowerShell.

### Hợp đồng API qua Gateway và luồng frontend ở giai đoạn 6

[NEX-009](https://github.com/TuanThanh-dev19/Nexora-Microservices/issues/9) kiểm thử trên máy local. Chỉ phiên chạy thử chuyển Identity, Catalog và Ticket sang các cổng 8083, 8084 và 8085. Monolith ở 8081 tiếp tục phục vụ thông báo, public health và tài liệu qua Gateway ở 8080. Không đổi cấu hình mặc định hoặc thực hiện cutover.

- `GatewayContractIntegrationTest` gọi Gateway thật với năm HTTP server giả lập. Cả 63 thao tác trong 55 đường dẫn của `tests/contracts/openapi-monolith.json` đến đúng đích. Kiểm tra method, URI có query lặp và ký tự mã hóa, Bearer, lọc header nội bộ, body mẫu, status, Location, ProblemDetail và CORS. Đây là kiểm thử chuyển tiếp. Dữ liệu nghiệp vụ và multipart được kiểm tra riêng trên service thật.
- Script đọc trực tiếp OpenAPI của Identity, Catalog và Ticket vì `/v3/api-docs` qua Gateway vẫn trả tài liệu monolith. Khớp 59 cặp method/path và khai báo requestBody. Sai khác về tham số, mã phản hồi, nội dung phản hồi và schema được in ra để rà soát. Script dừng nếu thiếu, thừa, trùng thao tác hoặc khác khai báo requestBody.
- Còn 16 thao tác Ticket khác mô tả phản hồi. Trong đó 13 thiếu một số mã lỗi đã mô tả ở baseline, 3 thao tác dashboard và báo cáo bổ sung 503. Bốn API danh sách mô tả tham số truy vấn khác baseline. API đọc ảnh khai báo `*/*` và `byte` thay cho JPEG/PNG và `binary`. Schema `UserReference` của Catalog và `UserSummary` của Ticket khác cấu trúc cùng tên trong OpenAPI gộp. Cần đối chiếu theo từng DTO trước khi dùng tài liệu để sinh client.
- Newman chạy bộ Postman qua Gateway với 59 request và 114 assertion đạt. Chrome chạy giao diện thật qua Vite, tắt mock, dùng phiên riêng cho từng vai trò. Người báo tạo phiếu có ảnh, quản lý xem xét và phân công, kỹ thuật viên mở công việc, ghi nhật ký, tải ảnh và hoàn tất. Người báo tải lại ảnh kết quả, so sánh từng byte và đóng phiếu. Kiểm tra dashboard, dòng báo cáo và mã phiếu trong CSV. SQL tạm có 3 phiếu đã đóng và 6 sự kiện outbox đang chờ. Chưa kiểm thử phát sự kiện Kafka.

#### Chạy lại trên PowerShell

Cần Java 21, Python 3.11, Docker, Node/npm, Chrome, các JAR đã build trong `target` của backend, Gateway, Identity, Catalog, Ticket và Notification, cùng dependency của frontend. Dùng môi trường local đã cấu hình `.env`, SQL/Mongo baseline, dữ liệu Identity/Catalog và `tests/postman/local.postman_environment.json` tương ứng với bộ Postman, gồm địa điểm Campus chính. Không cần chạy lại script tạo dữ liệu baseline. Để trống các cổng 8080, 8081, 8083–8086 và 5173.

```powershell
# Từ thư mục gốc
Push-Location services/api-gateway
.\mvnw.cmd verify
Pop-Location
npm.cmd ci --prefix tests/e2e
python tests/e2e/run_gateway.py --browser
```

Bỏ `--browser` để chỉ chạy API. Script dùng `npx` chạy Newman 6.2.1 trong thư mục Postman. SQL Server, MongoDB và thư mục ảnh của Ticket được tạo tạm cho mỗi lần chạy. Script kiểm tra mã danh mục ngẫu nhiên qua Gateway trước khi ghi phiếu và thu dọn tài nguyên khi kết thúc.

### Chuẩn hóa OpenAPI ở giai đoạn 6

[NEX-010](https://github.com/TuanThanh-dev19/Nexora-Microservices/issues/10) cập nhật mô tả API mà không đổi JSON nghiệp vụ, route mặc định hay snapshot `tests/contracts/openapi-monolith.json`. Các chênh lệch ghi tại NEX-009 là kết quả trước khi chuẩn hóa.

- Đã khôi phục khai báo lỗi cho 13 thao tác, tham số lọc cho 4 API và nội dung nhị phân JPEG/PNG. API đọc ảnh chỉ nhận hai ID trên đường dẫn. Map dùng để từ chối query lạ được ẩn khỏi tài liệu.
- Giữ `503 application/problem+json` khi service phụ thuộc không khả dụng ở dashboard và hai API báo cáo. Bổ sung phản hồi 200 JSON và CSV vốn thiếu trong tài liệu gộp.
- Tách `AssetHistoryUserReference` (có email), `AssignmentUserSummary` (id và fullName) và `AssignmentTechnicianSummary` (technicianId và fullName). Trường kỹ thuật viên trong nhật ký vẫn là `id`.
- `tests/e2e/run_gateway.py` tạo kỳ vọng từ snapshot trong bộ nhớ và khai báo rõ các điều chỉnh trên. Script đối chiếu 59 thao tác của Identity, Catalog và Ticket, gồm quyền truy cập khai báo, tham số, requestBody, mã phản hồi, content, header và schema. Sai lệch sẽ làm lượt kiểm thử thất bại. Bốn thao tác notification/public vẫn do monolith phục vụ. Gateway chưa gộp tài liệu của các service.

### Phát sự kiện Ticket sang Kafka

[NEX-011](https://github.com/TuanThanh-dev19/Nexora-Microservices/issues/11) bổ sung publisher cho hai loại sự kiện có sẵn `TICKET_ASSIGNED` và `TICKET_RESOLVED`. Transaction nghiệp vụ chỉ ghi outbox. Publisher lấy từng sự kiện sau commit, kết thúc giao dịch SQL trước khi gửi và chỉ ghi `PUBLISHED` khi Kafka xác nhận với `acks=all`.

- Flyway V8 thêm `event_sequence` cho các dòng mới. Dữ liệu V7 được xếp theo `created_at`, ưu tiên phân công trước giải quyết khi trùng thời điểm, rồi theo ID phân công và ID sự kiện. V7 không lưu thứ tự tuyệt đối khi trùng thời điểm. Cần sao lưu và đối chiếu các dòng tồn khi triển khai trên dữ liệu thật.
- Key Kafka là ID ticket dạng chuỗi. Giá trị JSON gồm `eventId`, `eventKey`, `eventType`, `aggregateId`, `sequence`, `payloadVersion`, `createdAt` và object `payload` từ `TicketOutboxWriter`. Sequence tăng, có thể có khoảng trống. Giữ ổn định số partition khi cần bảo toàn thứ tự theo key.
- Chỉ sự kiện đầu tiên chưa phát của một ticket được nhận xử lý. Trạng thái `PUBLISHING` hết hạn sau 60 giây. Số lần thử ngăn tiến trình cũ cập nhật trạng thái của lượt mới. Khi gửi lỗi, lưu loại lỗi và chuyển `FAILED`, thử lại sau 1, 2, 4… tối đa 300 giây. Ticket khác vẫn có thể tiếp tục.
- Nếu Kafka nhận bản tin trước khi SQL lưu xác nhận, sự kiện có thể được gửi lại. Consumer NEX-014 sử dụng cả `eventId` và `eventKey` để chống trùng. Publisher audit của NEX-015 đọc bảng riêng.

#### Vận hành và kiểm tra

Publisher mặc định tắt. Trước khi bật, kiểm tra broker, quyền ghi topic, thời gian lưu và các sự kiện cũ chưa phát. Cấu hình `KAFKA_BOOTSTRAP_SERVERS`, `TICKET_OUTBOX_TOPIC` (mặc định `nexora.ticket.events.v1`) và `TICKET_OUTBOX_ENABLED=true` cho Ticket Service rồi khởi động lại. Cấu hình broker có xác thực qua Spring Kafka của môi trường triển khai. Không lưu thông tin xác thực trong Git.

Mỗi lượt xử lý tối đa 50 sự kiện, nghỉ `TICKET_OUTBOX_POLL_MS` (mặc định 1000 ms). Mỗi phút kiểm tra và cảnh báo khi số dòng chưa phát đạt `TICKET_OUTBOX_WARN_BACKLOG` (mặc định 100). Kiểm tra lỗi bằng truy vấn sau trong DB Ticket.

```sql
SELECT status, COUNT_BIG(*) AS events, MIN(created_at) AS oldest_event, MAX(attempts) AS max_attempts
FROM dbo.ticket_outbox
WHERE status <> 'PUBLISHED'
GROUP BY status;
```

Kiểm tra broker và cấu hình nếu backlog tăng. Sau khi khắc phục, publisher tự thử lại. Để tạm dừng, đặt `TICKET_OUTBOX_ENABLED=false` rồi khởi động lại. Giữ nguyên các dòng đang chờ, không đánh dấu đã phát thủ công.

Từ `services/ticket-service`, chạy với Docker trên PowerShell.

```powershell
$env:RUN_SQLSERVER_IT = 'true'
$env:RUN_MONGODB_IT = 'true'
$env:RUN_KAFKA_IT = 'true'
.\mvnw.cmd verify
```

Các ca Kafka dùng SQL Server và Kafka riêng trong Testcontainers, điều khiển từng lượt poll để kiểm tra thứ tự, tranh chấp, rollback, lỗi broker, phục hồi lượt hết hạn, phát lại sau lỗi SQL và nâng cấp từ V7. Bộ kiểm thử giao diện chủ động tắt publisher để kiểm tra số dòng chờ và tránh phát dữ liệu mẫu ra broker bên ngoài.

Kết quả local của NEX-011 gồm 134/134 test Ticket, trong đó có 7 ca tích hợp Kafka. Trong lượt kiểm tra riêng với publisher tự động và topic tạm mới có 3 partition, Postman và Chrome đã tạo và đóng 3 phiếu. SQL ghi nhận 6 sự kiện PUBLISHED với một lần thử mỗi dòng. Tổng offset cuối của 3 partition là 6. Lượt này chưa kiểm tra phía nhận thông báo.

### Notification Service ở giai đoạn 7

[NEX-012](https://github.com/TuanThanh-dev19/Nexora-Microservices/issues/12) tách API danh sách, số chưa đọc và đánh dấu đã đọc sang [Notification Service](services/notification-service/README.md) chạy ở cổng 8086. Service xác minh tài khoản qua REST nội bộ với Identity. Database `nexora_notification` có tài khoản chỉ được cấp quyền trên database này. Gateway mặc định vẫn dùng monolith.

- Chạy `mvn verify` với `RUN_MONGODB_IT=true` đạt 5 ca unit và 17 ca tích hợp MongoDB. Các tình huống gồm phân trang, quyền theo người nhận, lỗi Identity, yêu cầu đồng thời, ObjectId và khóa sự kiện duy nhất. Kiểm tra riêng qua Gateway trả 503 khi dừng Identity hoặc MongoDB thử nghiệm.
- Script E2E hiện đối chiếu 62 thao tác OpenAPI của bốn service nghiệp vụ, giữ public health ở monolith. Bộ Postman đạt 59 request, 114 assertion. Chrome đã mở chuông thông báo, đọc bản ghi mẫu và xác nhận số chưa đọc giảm từ 1 xuống 0, sau đó hoàn tất luồng Ticket.
- Dữ liệu thông báo thử của trình duyệt nằm trong MongoDB tạm.

[NEX-013](https://github.com/TuanThanh-dev19/Nexora-Microservices/issues/13) đã [sao lưu, khôi phục thử và đối chiếu bản chụp local](infrastructure/mongodb/NOTIFICATION_MIGRATION.md). Trong 68 thông báo, 12 bản ghi hợp lệ đều chưa đọc. 56 bản ghi thiếu cả người nhận và ticket được lưu riêng, gồm một bản ghi phát sinh khi chạy lại kiểm thử SQL trước khi tách MongoDB thử nghiệm. Nguồn `audit_events` rỗng, đã tạo đủ 4 index ở đích và kiểm thử riêng với dữ liệu mẫu. Các phản hồi GET qua Gateway khớp monolith cho 6 tài khoản.

[NEX-014](https://github.com/TuanThanh-dev19/Nexora-Microservices/issues/14) bổ sung [consumer Kafka của Notification](services/notification-service/KAFKA_CONSUMER.md). Consumer xử lý hai sự kiện v1, giữ trạng thái đã đọc khi phát lại và từ chối khóa thuộc dữ liệu cách ly. Bản tin lỗi được gửi đến DLT. Khi gửi DLT thất bại, consumer giữ offset để thử lại.

Đã kiểm tra 3 ticket đóng tạo 6 sự kiện qua Kafka và 6 document khớp UUID, khóa nghiệp vụ và người nhận. Chrome mở và đọc thông báo giải quyết ticket. Các bài kiểm thử chạy bằng hạ tầng tạm. Publisher và consumer mặc định tắt. Trước khi chuyển route cần đối soát thay đổi sau bản chụp, kiểm tra backlog và các ID tái sử dụng, sau đó thử chuyển lưu lượng và hoàn tác trong cửa sổ đóng ghi.

[NEX-015](https://github.com/TuanThanh-dev19/Nexora-Microservices/issues/15) thêm [Audit Log cho 9 thao tác Ticket](services/notification-service/AUDIT_SCOPE.md). Flyway V9 tạo `dbo.ticket_audit_outbox` trong database Ticket. Actor được xác định từ danh tính đã xác thực. Các thay đổi ghi SQL và audit cùng commit hoặc rollback. Consumer ghi vào `nexora_notification.audit_events` theo UUID, dùng group và DLT riêng. Không bổ sung API công khai.

Trong lần E2E có đổi kỹ thuật viên, 24 dòng audit của 3 ticket khớp 24 document và đủ 9 hành động. Có 6 thông báo như trước. Đã phục hồi bản sao SQL V7 trong container tạm, nâng cấp qua V8 và V9 rồi thử khôi phục về V7. Chưa triển khai audit cho 19 thao tác quản trị khác.

[NEX-016](https://github.com/TuanThanh-dev19/Nexora-Microservices/issues/16) đã [đối soát và diễn tập chuyển Gateway](services/notification-service/CUTOVER.md). 68 thông báo nguồn khớp 12 bản ghi trong hộp thư và 56 bản ghi cách ly. Hai phía có 0 audit lịch sử. Trên bản sao, Gateway đã đi từ monolith sang Notification Service rồi trở lại monolith. Cả hai lần chuyển đều giữ thời điểm đọc đầu tiên. Khi mất kết nối đến Notification Service, Gateway trả HTTP 503 và không ghi sang monolith.

Sau khi sao lưu và thử phục hồi, Flyway của Ticket đã nâng SQL local từ V7 lên V9. Cả hai outbox trống. Trong bài E2E có đóng đầu vào, Kafka tạm đã xử lý đủ 6 thông báo và 24 audit, cả hai group có lag bằng 0 và hai DLT trống. Local chưa có broker thường trực, vì vậy route mặc định vẫn giữ nguyên.

### Giao tiếp giữa các service ở giai đoạn 8

[NEX-017](https://github.com/TuanThanh-dev19/Nexora-Microservices/issues/17) đưa kiểm tra khóa nội bộ vào Spring Security của Identity và Catalog. Client kiểm tra định danh trả về, chặn chuyển hướng và giới hạn thử lại cho GET và xác thực tham chiếu. Danh sách kỹ thuật viên lấy đủ vai trò trong một truy vấn và tạo hồ sơ còn thiếu bằng một lệnh SQL. Xem [sơ đồ, cách kiểm thử và rollback](services/INTERNAL_REST.md).

Khi nghiệm thu giai đoạn 10, chạy thử hướng dẫn trong README từ môi trường sạch. Bàn giao cho người dùng các bước cấu hình, khởi động, kiểm tra sức khỏe, đăng nhập theo vai trò, demo một ticket, dừng và khởi động lại mà vẫn giữ dữ liệu.

### Môi trường Docker ở giai đoạn 9

[NEX-018](https://github.com/TuanThanh-dev19/Nexora-Microservices/issues/18) tách hạ tầng demo khỏi baseline. Xem [cách khởi động, kiểm tra phân quyền database, Kafka và phục hồi năm volume](infrastructure/docker/README.md). Bộ dữ liệu mới chỉ có quản trị viên demo và dữ liệu khởi tạo của từng service. Nghiệm thu nghiệp vụ với dữ liệu chuyển từ monolith và quyết định chuyển lưu lượng thật vẫn là các bước riêng.

### Nghiệm thu giai đoạn 10 · [NEX-019](https://github.com/TuanThanh-dev19/Nexora-Microservices/issues/19)

[Hướng dẫn E2E, ERD, demo, đối soát và rollback](docs/microservices/12-acceptance.md) dùng hai môi trường riêng. Trên Compose mới, Newman và Playwright tạo 3 phiếu, 4 ảnh, 6 thông báo và 24 audit cho 9 thao tác. Đã thử ngắt và khôi phục Catalog, Identity. Bản khôi phục 5 volume cũng khớp dữ liệu, quyền tải ảnh, offset Kafka và DLT.

Đối soát baseline cục bộ ngày 24/12/2026 khớp 123 dòng trong 26 bảng và 6 tệp khi so với bản sao cục bộ. Mốc sequence nguồn là 100 và đích là 200. MongoDB có 12 thông báo trong hộp thư, 56 bản cách ly, 0 bình luận và 0 audit lịch sử. Dữ liệu baseline chưa được đưa vào volume demo. Chưa chuyển lưu lượng thật hay xác nhận CI từ GitHub.

Đã phát hiện 9 bộ đếm IDENTITY thấp hơn nguồn. Sau khi sao lưu, chạy CHECKDB và diễn tập trên bản khôi phục, đã nâng 9 bộ đếm của `nexora_ticket` local lên 10001 theo xác nhận của chủ dự án. Đối soát lại các bảng, tệp và MongoDB đạt. Lần chuyển khác phải lấy mốc từ nguồn tại thời điểm đóng ghi.

## 6. Tiêu chí nghiệm thu tổng thể

- Build và chạy từng service riêng bằng Java 21, deploy cùng frontend + SQL/Mongo/Kafka qua một lệnh Compose; health/readiness đúng dependency; không secret hardcode trong code/compose mặc định runtime.
- Mọi public API `/api/v1` đang hoạt động giữ method, shape, status, header, pagination, validation, quyền và lỗi; các API bị khóa theo `demoScope` không tự bật. Frontend không cần đổi endpoint hay cơ chế token.
- DB/user riêng; kiểm tra quyền DB chứng minh app A không `SELECT`/`UPDATE` DB B; không có import JPA entity/repository của service khác hay cross DB SQL trong runtime.
- Ticket/assignment/work log/capacity cùng transaction: các test cạnh tranh không vượt capacity, chỉ một active assignment, `@Version` và rollback đúng; external reference được xác thực qua REST. Notification/audit được phát qua outbox sau commit và consumer idempotent.
- Đối soát row/document/file/sequence/ID/metadata và restore backup thành công; test outage và retry không sinh ticket hoặc notification trùng; Postman + browser frontend flow pass.

## 7. Rủi ro và cách giảm

| Rủi ro đã thấy trong source | Ảnh hưởng / quyết định đề xuất |
| --- | --- |
| Tách `Ticket` khỏi `Location`/`Asset`/`AppUser` làm mất khóa SQL/FK xuyên DB. | REST validation + revision check + ID vô hướng, đóng ghi khi cutover. **Không thể bảo đảm cùng mức atomicity** nếu Catalog đổi asset/location đúng lúc Ticket tạo phiếu; phải ghi nhận giới hạn này trong acceptance hoặc xem lại ranh giới service. Không che bằng retry vô hạn hoặc distributed transaction. |
| `technician_profiles` và `technician_service_areas` đang FK sang `app_users`/`locations`; capacity count nằm ở assignments. | Đưa profile/skill/area vào Ticket DB, user/location chỉ là ID; khóa profile và assignment trong Ticket transaction. Identity/Catalog được hỏi tức thời cho role/active/location; thay đổi song song ở service khác vẫn có race và cần test/giới hạn tương ứng. |
| Response ticket và report đang join tên user/catalog hiện hành. | Dùng batch REST resolution; giữ shape và thứ tự, không trả snapshot stale như thể dữ liệu mới. Với dependency outage trả 503; test hiệu năng và pagination. |
| JWT roles có thể cũ sau khi admin khóa/đổi role, trong khi code hiện tại gọi `AuthService.getCurrentUser`. | Không phân quyền chỉ từ claim; mỗi request protected cần Identity ACTIVE/role hiện hành. Kiểm tra role change/disable tức thời và failure mode fail closed. |
| Listener cũ của monolith có thể mất sự kiện sau commit. | Ticket dùng hai outbox SQL và hai kênh Kafka. Các thao tác ngoài phạm vi 9 hành động cần xác nhận riêng, không tự dựng lại audit cho dữ liệu cũ. |
| V5/V6/V14 trộn domain, V8 có điều kiện xóa, bản schema tổng hợp không phải migration độc lập. | DDL service mới từ trạng thái cuối, bảo toàn Flyway cũ; backfill trước V8 và đối soát trước khi xóa/route cutover. |
| File attachment là local path, còn Docker scale/restart sẽ đổi filesystem. | Ticket Service sở hữu một persistent volume duy nhất; kiểm tra `storage_key`, quyền và hash; chưa chạy nhiều replica ghi file cho tới khi chuyển storage theo kế hoạch riêng. |
| Test tích hợp có thể bị bỏ qua khi thiếu biến môi trường. | Bật Docker và các cờ RUN_SQLSERVER_IT, RUN_MONGODB_IT, RUN_KAFKA_IT hoặc RUN_MIGRATION_IT theo module. Kiểm tra số test bị bỏ qua trước khi nghiệm thu. |

## 8. Điểm cần xác nhận trước khi sửa source

Xác nhận ranh giới sở hữu tại mục 2, đặc biệt **Technician Profile/Skill/Service Area/Capacity thuộc Ticket Operations** và Ticket comments thuộc Mongo DB của Ticket. Đồng thời xác nhận mức chấp nhận đối với race giữa Ticket và Catalog/Identity ở mục 7: database per service không thể giữ khóa/FK xuyên DB như monolith. Nếu yêu cầu tuyệt đối cùng mức nhất quán lúc Catalog sửa tài sản/địa điểm đồng thời với tạo ticket, cần điều chỉnh ranh giới service hoặc thêm giao thức reservation/coordination và kiểm thử riêng trước khi bước 3 bắt đầu.
