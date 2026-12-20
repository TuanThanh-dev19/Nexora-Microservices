# API baseline trước khi tách service

Nguồn: controller/DTO tại commit `1714cf5c01ac43957403751d2de1c27961d1ea7d` và các API client trong `frontend/src/features`. Inventory tĩnh bên dưới đã được đối chiếu với `/v3/api-docs` của monolith chạy trên SQL Server/MongoDB thật; snapshot OpenAPI 3.1.0 nằm tại `tests/contracts/openapi-monolith.json` (55 path, 63 operation, 84 schema). Postman CLI baseline: 59 request, 114 assertion, 0 fail. Gateway phải được so sánh tự động với snapshot này sau khi route được chuyển.

Mọi route bên dưới có prefix `/api/v1`. Gateway giữ nguyên path, method, request/response DTO, mã trạng thái, `Content-Type`, `Location` và `ProblemDetail` khi chuyển upstream. Một số path ở nhiều controller nhưng khác HTTP method; gateway route theo prefix chủ sở hữu, không sửa URI. `/internal/**` chỉ dành cho service và không được gateway công khai.

| Service đích | Method và path hiện có |
| --- | --- |
| Identity | `POST /auth/login`; `GET /auth/me`; `GET, POST /admin/users`; `GET /admin/users/{userId}`; `PATCH /admin/users/{userId}/status`; `PUT /admin/users/{userId}/roles` |
| Campus Catalog | `GET /locations`; `GET /locations/{locationId}`; `GET /locations/{locationId}/eligible-assets`; `POST /admin/locations`; `PUT /admin/locations/{locationId}`; `GET /equipment-types`; `POST /admin/equipment-types`; `PUT /admin/equipment-types/{equipmentTypeId}`; `GET, POST /assets`; `GET, PUT /assets/{assetId}`; `GET /assets/{assetId}/status-history`; `POST /assets/{assetId}/status` |
| Ticket Operations: category/SLA/skill | `GET /categories`; `GET /categories/{categoryId}/published-form`; `GET /sla-policies`; `GET, POST /admin/categories`; `PUT /admin/categories/{categoryId}`; `GET /admin/categories/{categoryId}/form-versions`; `POST /admin/categories/{categoryId}/form-versions/drafts`; `GET, PUT /admin/form-versions/{formVersionId}`; `POST /admin/form-versions/{formVersionId}/publish`; `POST /admin/form-versions/{formVersionId}/archive`; `GET /admin/skills`; `GET /skills` |
| Ticket Operations: technician | `GET /technicians`; `GET /technicians/me`; `GET, PUT /technicians/{technicianId}`; `PUT /technicians/{technicianId}/skills`; `PUT /technicians/{technicianId}/service-areas`; `GET /technicians/me/assigned-tickets` |
| Ticket Operations: ticket | `GET, POST /tickets`; `GET /tickets/{ticketId}`; `GET /tickets/{ticketId}/eligible-technicians`; `POST /tickets/{ticketId}/review`; `POST /tickets/{ticketId}/assign`; `POST /tickets/{ticketId}/reassign`; `POST /tickets/{ticketId}/start`; `GET, POST /tickets/{ticketId}/work-logs`; `POST /tickets/{ticketId}/resolve`; `POST /tickets/{ticketId}/close`; `POST /tickets/{ticketId}/attachments`; `GET /tickets/{ticketId}/attachments/{attachmentId}/content` |
| Ticket Operations: queries | `GET /dashboard/summary`; `GET /reports/tickets`; `GET /reports/tickets/export` |
| Notification | `GET /notifications`; `GET /notifications/unread-count`; `PATCH /notifications/{notificationId}/read` |
| Public health | `GET /public/health` (gateway hoặc route tới service tương thích) |

## Bất biến cần kiểm tra bằng contract test

- Login cấp Bearer JWT HS256 8 giờ, `sub` là ID, `roles` là role code; `/auth/me` đọc trạng thái và role hiện hành từ DB. 401/403 theo `SecurityConfig`, `ProblemAuthenticationEntryPoint`, `ProblemAccessDeniedHandler`.
- `POST /tickets`: multipart part `ticket` kiểu JSON, 0–5 `files` JPEG/PNG, tối đa 5 MiB/file và 30 MiB/request; 201 có `Location: /api/v1/tickets/{id}`. Không tự retry request này khi timeout.
- Ticket workflow dùng `version`; visibility che ticket không có quyền bằng 404; assignment có một active record/ticket, capacity, work log trước resolve, requester đóng phiếu. So sánh chính xác `TicketActionResultResponse`, `TicketDetailResponse`, `PageResponse` và các mã 400/401/403/404/409/413/415/422.
- Category draft/publish/archive giữ revision và validation; catalog asset/location giữ quy tắc active, hierarchy, eligible-assets, status-history và version; technician profile/skill/service-area giữ shape cũ dù đổi service sở hữu.
- Notification chỉ trả document của chính người dùng, `mark-read` idempotent; report giữ JSON, CSV, Asia/Bangkok, giới hạn export 10.000.
- Giữ error `application/problem+json`, `type`, `fieldErrors`; frontend Axios tiếp tục dùng `/api/v1` và 401 để xóa session.

Nguồn kiểm thử hiện có: `backend/src/test/java/com/nexora/ticket/testsupport/*ApiContract.java`, `tests/postman/ticket-regression.postman_collection.json`, `frontend/src/features/**/api/*Api.test.js` và `frontend/src/shared/api/httpClient.test.js`. Các hành vi bị khóa trong `frontend/src/shared/config/demoScope.js` không được bật trong quá trình migration.
