# Phan Tuấn Thành - Sổ tay thuyết trình và vấn đáp Final Nexora

Soạn ngày 10/11/2026 cho Phan Tuấn Thành, tài khoản Git `TuanThanh-dev19`, email tác giả `phanthanh19112005@gmail.com`. Đối chiếu source trong working tree tại HEAD `9f3149c` và lịch sử commit đã tích hợp vào HEAD. Working tree có các thay đổi chưa commit; các SHA dưới đây chứng minh đóng góp lịch sử, không đại diện cho toàn bộ trạng thái đang sửa.

Tài liệu này dùng để luyện nói và mở code khi hỏi đáp. Các đoạn trong ngoặc kép là lời nói mẫu cần hiểu rồi diễn đạt lại. Lần soạn này đọc source, Git và tài liệu; chưa chạy lại app, application tests hoặc live demo.

## 1. Cách sử dụng và yêu cầu từ hướng dẫn

Nguồn tiêu chí: [Hướng dẫn project và interview, 4 trang](D:/FA2026/SBA301/SBA301_Student_Guide_project_Interview.pdf). PDF có ví dụ Flutter/Dart; Nexora thực tế dùng React và Spring Boot, nên trình bày theo source thực tế. Việc áp dụng rubric của lớp cần theo thông báo giảng viên.

Final gồm Documentation 1 điểm, Team Collaboration & Integration 1 điểm, Slides & Presentation 1 điểm, Implemented Features Demo 3 điểm, Code Understanding/Defense/Q&A 4 điểm. Bonus tối đa 0,5 chỉ khi được giảng viên xác nhận; tổng Final không quá 10. Final có demo; hai checkpoint không demo.

Với mỗi công việc, luyện theo đúng khung của hướng dẫn:

**Mục đích -> Thao tác/đầu vào -> Xử lý/state/data -> Kết quả -> Lỗi -> Vì sao thiết kế như vậy -> Nếu đổi yêu cầu.**

Đọc mục 2-4 trước để có bức tranh chung. Mục 5 là các thẻ công việc; luyện mỗi thẻ 45-90 giây. Mục 6-9 dùng cho demo, câu hỏi sâu và kiểm tra trước buổi bảo vệ. Có thể tra cứu thêm bản phân tích sâu đang có tại [02_Code_Explanation.md](D:/FA2026/SBA301/campusfix/docs/individual-code-defense/02_Code_Explanation.md) và [03_Defense_QA.md](D:/FA2026/SBA301/campusfix/docs/individual-code-defense/03_Defense_QA.md).

## 2. Lời giới thiệu cá nhân khoảng 60 giây

> Em là Phan Tuấn Thành, phụ trách nền tảng dữ liệu và nhiều phần của vòng đời phiếu sự cố trong Nexora. Ở giai đoạn đầu, em xây dựng cấu trúc dự án, schema SQL Server, nền tảng MongoDB và các entity user, technician, ticket. Ở phần nghiệp vụ, em làm API đọc danh sách và chi tiết phiếu, UI điều phối và UI công việc kỹ thuật viên; triển khai review, gia cố assign, đổi kỹ thuật viên, hoàn thiện đóng phiếu và upload ảnh kết quả. Các luồng này có phối hợp với thành viên khác: eligibility và assign ban đầu của Huy; backend start, work log và resolve của Oanh; storage và API đọc ảnh của Thái. Em tập trung bảo đảm thao tác đúng quyền, đúng trạng thái, không ghi đè dữ liệu cũ và giữ lịch sử xử lý. Em có thể minh họa đóng góp bằng commit và trace từ thao tác trên giao diện đến API, service và database.

Ví dụ nghiệp vụ xuyên suốt: **máy chiếu phòng học bị hỏng**. Người báo tạo phiếu; quản lý xem xét và giao người; kỹ thuật viên xử lý, lưu nhật ký, ảnh; người báo xác nhận đóng phiếu. Đây là ví dụ để giải thích, không khẳng định là dữ liệu seed cụ thể đã có.

## 3. Use case và phạm vi công việc cá nhân

Tên và ID đối chiếu bảng UC trong [báo cáo Word hiện tại](D:/FA2026/SBA301/campusfix/docs/Group2_Docs_Project.docx). UC là hành vi có giá trị với actor; entity, migration, khóa DB và hook là các công việc kỹ thuật hỗ trợ UC.

| Use case | Actor, điều kiện và kết quả chính | Phần của Thành | Task, commit tiêu biểu |
|---|---|---|---|
| UC19 Filter Tickets; UC20 View Tickets | User đăng nhập; lọc/phân trang trong phạm vi được xem; không thay đổi nghiệp vụ | Read API, visibility, UI list, URL filters, refactor. Keyword UC11 do Thoại Thanh bổ sung | NEX-021 / #35; `1d4d54d`, `cf0aa38` |
| UC21 View Ticket Details | User có quyền; xem phiếu, form đã lưu, lịch sử, phân công và ảnh | Read detail/DTO, UI detail và tích hợp | NEX-021 / #35, NEX-037 / #60; `1d4d54d`, `f615480` |
| UC22 Review Ticket | Manager/Admin; SUBMITTED -> UNDER_REVIEW | API review và UI điều phối | NEX-035 / #58, NEX-047 / #79; `dfcfa40`, `429218b` |
| UC23 Assign Technician, dùng eligibility UC10 | Manager/Admin; UNDER_REVIEW -> ASSIGNED trong demo chính; ứng viên đủ điều kiện | UI; gia cố assign bằng lock, version, kiểm eligibility lúc ghi. Huy làm nền ban đầu | #58, #79; `dfcfa40`, `429218b` |
| UC26 Reassign Technician, dùng UC10 | Manager/Admin; phiếu ASSIGNED, có người hiện tại, chọn người khác, nhập lý do; giữ ASSIGNED | API, transaction, history, migration V12 và UI | NEX-051 / #92; `13e9c00` |
| UC33 View Assigned Work | Technician; xem công việc hiện tại ở ASSIGNED/IN_PROGRESS | My Work UI, hook/client và tích hợp API của Oanh | NEX-036 / #59; `5d831a5`, `3129613` |
| UC34 Start Ticket Work | Current technician; ASSIGNED -> IN_PROGRESS | UI và tích hợp; backend do Oanh | #59; `5d831a5`, `3129613` |
| UC35 Record Work Log; UC46 View Work Logs | Current technician ghi log ở IN_PROGRESS; API đọc log kiểm visibility | UI ghi/đọc log, validation và trạng thái chờ/lỗi; backend do Oanh | #59; `5d831a5`, `3129613` |
| UC36 Resolve Ticket | Current technician; IN_PROGRESS, có log đã lưu; lưu outcome/summary, chuyển RESOLVED, kết thúc assignment | UI và tích hợp backend của Oanh | #59; `5d831a5`, `3129613` |
| UC24 Upload Work Result Images | Current technician; IN_PROGRESS; ghi ảnh WORK_RESULT và metadata, không đổi status | Upload API/service, client và UI; dùng lại storage/validator/cleanup của nhóm | NEX-050 / #88; `18a0219` |
| UC25 Close Ticket | Chính reporter có REQUESTER; RESOLVED -> CLOSED | Hoàn thiện close API/UI, xử lý user nhiều role; close có nền ban đầu của Oanh | NEX-045 / #77; `3129613` |
| UC39 View Ticket Attachments; UC40 Download Ticket Attachments | User có visibility; lấy ảnh có kiểm quyền rồi xem/tải bản local | UI preview/download và xử lý binary; content API/storage của Thái | NEX-037 / #60; `f615480` |

Các công việc nền tảng của bạn: khởi tạo repo/config/SQL (`4ad7654`, `cc4830d`, `94ccab1`, `f82add0`); Mongo (`c76bb07`); user/role (`9368bfe`); workforce (`0c0d2ef`); workflow contract (`d69667f`); ticket core/supporting (`45aee8d`, `ee11d14`); branding (`9738eb9`); báo cáo/slide và tổng hợp bàn giao (`5cd03ec`, `9f3149c`).

Phân biệt nội dung thiết kế và runtime: contract assign cho phép cả REOPENED, nhưng thao tác reopen đang tắt; demo dùng UNDER_REVIEW. UC27 Unassign được tài liệu hiện tại mô tả là kế hoạch, chưa có API thực thi. Comments, feedback, reject, cancel, unassign, reopen, force-close đang tắt trong [demoScope.js](D:/FA2026/SBA301/campusfix/frontend/src/shared/config/demoScope.js). Category filter có trong mô tả tổng quát UC19 nhưng parser/API hiện chỉ hỗ trợ status, priority, location và keyword cùng pagination/sort.

## 4. Sơ đồ và từ khóa để nói dễ hiểu

```mermaid
flowchart LR
  A[Người dùng thao tác] --> B[React page / component]
  B --> C[Hook: query hoặc mutation]
  C --> D[ticketApi: gửi HTTP]
  D --> E[Controller: nhận request]
  E --> F[Service: quyền và nghiệp vụ]
  F --> G[Repository / SQL Server]
  F --> H[Private file storage khi upload]
  F --> I[Event sau SQL commit khi có phát event]
  I --> J[MongoDB]
  G --> K[DTO response]
  K --> C
  C --> L[Cập nhật cache / tải lại / hiển thị kết quả]
```

Các nhánh file/Mongo chỉ dùng trong những luồng tương ứng; không phải mọi request đều ghi cả ba nơi.

```text
SUBMITTED --review--> UNDER_REVIEW --assign--> ASSIGNED
ASSIGNED --reassign--> ASSIGNED (đổi người, giữ lịch sử)
ASSIGNED --start--> IN_PROGRESS --resolve--> RESOLVED --reporter close--> CLOSED
IN_PROGRESS: có thể ghi work log và upload ảnh kết quả trước resolve.
```

| Từ khóa | Cách giải thích khi được hỏi |
|---|---|
| UI state | Dữ liệu tạm trên giao diện: dialog mở chưa, người được chọn, reason, ảnh đang chọn, pending/error |
| Server state | Dữ liệu đã lưu ở backend: status, version, assignments, work logs, attachments; React Query quản bản cache |
| Query / mutation | Query đọc dữ liệu; mutation gửi yêu cầu thay đổi dữ liệu |
| DTO | Gói dữ liệu API trả cho frontend; tránh đưa thẳng entity và thông tin storage nội bộ ra ngoài |
| Visibility | Người này được xem những phiếu nào; khác với quyền được sửa phiếu |
| Version | Số phiên bản của phiếu. Client gửi bản mình đã xem để server phát hiện xác nhận trên dữ liệu cũ |
| Lock | Cho các thao tác ghi liên quan chờ nhau trong DB để kiểm và sửa trên dữ liệu ổn định |
| Transaction | Nhiều thay đổi SQL cùng thành công hoặc cùng rollback |
| Flush / commit | Flush đẩy SQL xuống DB trong transaction; commit mới chốt giao dịch. Sau flush vẫn có thể rollback |
| Invalidate cache | Đánh dấu dữ liệu đã cũ để các query đang hoạt động tải lại sau mutation |

## 5. Các thẻ công việc và luồng code

### Việc 1. Khởi tạo dự án, SQL Server và schema

**Bạn làm:** cấu trúc repo/backend/frontend, chuyển stack DB sang SQL Server, schema có ràng buộc và bộ schema/kiểm tra; commits `4ad7654`, `e173198`, `cc4830d`, `3f26cfe`, `94ccab1`, `f82add0`, `23f8d2c`. Đây là công việc nền tảng dùng chung.

**Mở:** [compose.yaml](D:/FA2026/SBA301/campusfix/compose.yaml), [V1 user/role](D:/FA2026/SBA301/campusfix/backend/src/main/resources/db/migration/V1__create_user_and_role_tables.sql), [V4 workflow](D:/FA2026/SBA301/campusfix/backend/src/main/resources/db/migration/V4__create_ticket_workflow_tables.sql).

**Luồng:** cấu hình kết nối -> khởi động services -> Spring Boot kết nối DB -> Flyway áp dụng các migration chưa chạy -> JPA/repository thao tác trên schema -> DB kiểm foreign key, unique và check constraint.

**Nói mẫu:** “Em chuẩn bị cấu trúc và schema để các thành viên phát triển trên cùng mô hình dữ liệu. Ví dụ assignment liên kết với phiếu và technician, có ràng buộc để bảo vệ tính nhất quán. Kiểm tra ở Java cho thông báo rõ; ràng buộc DB tiếp tục chặn dữ liệu sai từ các đường ghi khác.”

**Lỗi / lý do / đổi yêu cầu:** lỗi kết nối hoặc migration khiến backend không sẵn sàng; đọc log nguyên nhân. Thêm cột cần migration mới, cập nhật mapping/DTO/test liên quan. Không sửa tùy tiện migration đã áp dụng. V13/V14 hiện là file chưa commit, không đưa vào bằng chứng commit lịch sử của bạn.

### Việc 2. MongoDB, document và audit sau commit

**Bạn làm:** cấu hình Mongo, nền tảng document/repository/service audit, notification và comment; backfill dữ liệu cũ; commit `c76bb07`. Notification nghiệp vụ/API/UI về sau do Oanh triển khai.

**Mở:** [AfterCommitAuditEventListener.java](D:/FA2026/SBA301/campusfix/backend/src/main/java/com/nexora/audit/event/AfterCommitAuditEventListener.java), [LegacyDocumentBackfillRunner.java](D:/FA2026/SBA301/campusfix/backend/src/main/java/com/nexora/migration/LegacyDocumentBackfillRunner.java).

**Luồng audit khi có publisher:** nghiệp vụ SQL phát `AuditEventRequested` trong transaction -> SQL commit -> listener `persistAfterSqlCommit` -> `AuditEventService.append` -> Mongo. SQL rollback thì listener AFTER_COMMIT không ghi audit. Không suy ra review/close hoặc mọi Ticket action đều phát audit event.

**Luồng backfill:** chỉ chạy khi bật property -> đọc bảng SQL legacy -> upsert Mongo -> đối chiếu số lượng -> ghi dấu xác minh cho bước migration tiếp theo.

**Nói mẫu:** “Em tách dữ liệu nghiệp vụ quan hệ ở SQL và xây dựng nền tảng document ở Mongo. Audit chạy sau SQL commit để tránh lưu nhật ký cho thao tác đã rollback. Hai kho chưa có transaction phân tán; nếu Mongo lỗi sau commit, SQL vẫn đã chốt và listener audit hiện ghi log lỗi.”

**Đổi yêu cầu:** muốn bảo đảm khôi phục audit khi crash/Mongo lỗi thì thêm durable outbox trong SQL, worker retry và idempotency. AFTER_COMMIT riêng lẻ chưa cung cấp bảo đảm đó. Chứng cứ test nguồn: [MongoPersistenceIntegrationTest.java](D:/FA2026/SBA301/campusfix/backend/src/test/java/com/nexora/MongoPersistenceIntegrationTest.java).

### Việc 3. User/role và nền tảng kỹ thuật viên

**Bạn làm:** AppUser/Role/UserRole, đồng bộ enum (`9368bfe`, `d69667f`); TechnicianProfile, Skill, skill/service-area relations và repositories (`0c0d2ef`). Auth/login và API quản trị là phần phối hợp của nhóm.

**Mở:** [AppUser.java](D:/FA2026/SBA301/campusfix/backend/src/main/java/com/nexora/user/entity/AppUser.java), [TechnicianProfile.java](D:/FA2026/SBA301/campusfix/backend/src/main/java/com/nexora/user/entity/TechnicianProfile.java).

**Luồng:** dữ liệu user/role được lưu -> technician profile liên kết user bằng `@MapsId` -> lưu capacity, available, skills và service areas -> eligibility service dùng các dữ liệu này để đánh giá ứng viên -> assign/reassign kiểm lại tại thời điểm ghi.

**Nói mẫu:** “Một technician vẫn là một user, nên profile dùng chung ID với user. Profile giữ mức tải tối đa và tình trạng sẵn sàng; các bảng quan hệ giữ kỹ năng và khu vực. Đó là dữ liệu đầu vào để quyết định có thể giao phiếu hay không.”

**Lỗi / lý do / đổi yêu cầu:** capacity không hợp lệ phải bị chặn; enum Java và VARCHAR SQL cần mapping khớp. Có `@Version` để hỗ trợ phát hiện ghi cũ. Thêm quy tắc ca trực cần bổ sung model/schema, cấu hình, eligibility, khóa cần thiết và test cạnh tranh. Không chỉ thêm ô chọn trên UI.

Chứng cứ test nguồn: [TechnicianPersistenceRepositoryTest.java](D:/FA2026/SBA301/campusfix/backend/src/test/java/com/nexora/user/repository/TechnicianPersistenceRepositoryTest.java).

### Việc 4. Ticket core và các dữ liệu đi kèm

**Bạn làm:** Ticket/ResolutionOutcome/repository (`45aee8d`); TicketFieldValue, TicketStatusHistory, TicketAttachment và repositories (`ee11d14`). Create API/form validation do Thoại Thanh triển khai.

**Mở:** [Ticket.java](D:/FA2026/SBA301/campusfix/backend/src/main/java/com/nexora/ticket/entity/Ticket.java), [TicketFieldValue.java](D:/FA2026/SBA301/campusfix/backend/src/main/java/com/nexora/ticket/entity/TicketFieldValue.java), [TicketStatusHistory.java](D:/FA2026/SBA301/campusfix/backend/src/main/java/com/nexora/ticket/entity/TicketStatusHistory.java).

**Luồng:** service tạo Ticket gắn reporter/category/formVersion/location -> field values lưu câu trả lời theo form -> status history lưu hành động và người thực hiện -> attachment lưu metadata -> read service ghép thành detail DTO. File ảnh thật được lưu riêng, không nằm trong metadata SQL.

**Nói mẫu:** “Ticket là bản ghi trung tâm. Câu trả lời động, lịch sử và ảnh được tách thành dữ liệu liên quan. Phiếu giữ đúng phiên bản form lúc tạo; nếu admin publish form mới thì phiếu cũ vẫn được đọc theo form cũ, tránh hiểu sai câu trả lời.”

**Lỗi / lý do / đổi yêu cầu:** entity kiểm form thuộc đúng category; DB tiếp tục bảo vệ liên kết. Thêm trường phiếu cần cập nhật migration/model/request/response/UI và test thích hợp. Nếu cho sửa form lịch sử, phải xác định cách chuyển đổi câu trả lời, không tự thay formVersion cũ bằng bản mới.

### Việc 5. Định nghĩa workflow contract

**Bạn làm:** tập trung metadata chuyển trạng thái, role/scope, requirements/effects; commit `d69667f`, chuyển package trong `1d4d54d`, giới hạn reassign trong `13e9c00`.

**Mở:** [TicketWorkflowContract.java](D:/FA2026/SBA301/campusfix/backend/src/main/java/com/nexora/ticket/service/TicketWorkflowContract.java), hàm `requireTransition` và `buildTransitions`.

**Luồng:** service truyền status hiện tại + action -> contract tra định nghĩa -> kiểm source status -> trả transition với target status hoặc ném lỗi -> service tự kiểm quyền, lý do, eligibility và thực hiện SQL/history.

**Nói mẫu:** “Contract là bảng luật chuyển trạng thái. Ví dụ review chỉ đi từ SUBMITTED sang UNDER_REVIEW. Em gom luật để các đường xử lý không tự đặt trạng thái tùy ý. Hàm requireTransition chỉ kiểm action có hợp lệ từ trạng thái đó; nó không tự kiểm hết quyền hay cập nhật database.”

**Đổi yêu cầu:** action mới cần enum/contract, request/controller/service, quyền, history, UI/feature flag, constraint liên quan và tests. Có metadata cho reopen/unassign chưa chứng minh có flow runtime. Test nguồn: [TicketWorkflowContractTest.java](D:/FA2026/SBA301/campusfix/backend/src/test/java/com/nexora/ticket/service/TicketWorkflowContractTest.java).

### Việc 6. Xem/lọc danh sách và xem chi tiết - UC19/20/21

**Bạn làm:** read API, visibility, DTO, UI list/detail và refactor; commits `1d4d54d`, `cf0aa38`, `f615480`. Không nhận keyword search UC11 là code riêng.

**Mở theo thứ tự:** [TicketListPage.jsx](D:/FA2026/SBA301/campusfix/frontend/src/features/tickets/pages/TicketListPage.jsx) -> [useTickets.js](D:/FA2026/SBA301/campusfix/frontend/src/features/tickets/hooks/useTickets.js) -> [ticketApi.js](D:/FA2026/SBA301/campusfix/frontend/src/features/tickets/api/ticketApi.js) -> [TicketController.java](D:/FA2026/SBA301/campusfix/backend/src/main/java/com/nexora/ticket/controller/TicketController.java) -> [TicketReadService.java](D:/FA2026/SBA301/campusfix/backend/src/main/java/com/nexora/ticket/service/TicketReadService.java) -> [TicketSpecifications.java](D:/FA2026/SBA301/campusfix/backend/src/main/java/com/nexora/ticket/repository/TicketSpecifications.java).

**Luồng danh sách:** mở trang/chọn filter -> đọc URL search params -> query key chứa người xem và bộ lọc -> `GET /api/v1/tickets` -> `TicketListQuery.from` kiểm tham số -> lấy user/roles hiện tại -> `visibleTo AND filters` trong DB -> sort/phân trang -> summary DTO -> UI hiển thị kết quả/empty/error.

**Quyền xem:** Manager/Admin xem toàn bộ; Requester xem phiếu tự báo; Technician xem phiếu từng được phân công, kể cả assignment đã kết thúc. User nhiều role hưởng hợp các phạm vi. Bộ lọc và count đều nằm trong phạm vi này.

**Luồng chi tiết:** chọn phiếu -> `useTicket` -> `GET /api/v1/tickets/{id}` -> `detail` kiểm visibility -> lấy form đã lưu, values, history, attachments, assignment history/currentAssignment -> map DTO -> render detail. Work logs được lấy bằng query/endpoint riêng; không nói tất cả đều nằm trong một detail response.

**Nói mẫu:** “Em lọc quyền ngay trong truy vấn DB, sau đó mới phân trang. Vì vậy danh sách lẫn tổng số đều đúng phạm vi được xem. Ở chi tiết, em lấy formVersion đã gắn với phiếu để hiển thị câu trả lời lịch sử chính xác.”

**Lỗi / lý do / đổi yêu cầu:** query sai trả 400; không tồn tại hoặc ngoài visibility cùng trả 404. Thêm category filter phải sửa parser, specification, URL/UI và test; thêm role phải sửa visibility và test role union. Test nguồn: [TicketReadApiContract.java](D:/FA2026/SBA301/campusfix/backend/src/test/java/com/nexora/ticket/testsupport/TicketReadApiContract.java).

### Việc 7. UI Manager, review và gia cố assign - UC22/23

**Bạn làm:** panel/modal, candidate dialog, hook/validation và UI (`dfcfa40`); API review, gia cố assign bằng kiểm dữ liệu lúc ghi, lock/version, DTO (`429218b`). Eligibility/assign ban đầu của Huy.

**Mở:** [TicketActionPanel.jsx](D:/FA2026/SBA301/campusfix/frontend/src/features/tickets/components/TicketActionPanel.jsx) -> [TicketAssignmentDialog.jsx](D:/FA2026/SBA301/campusfix/frontend/src/features/tickets/components/TicketAssignmentDialog.jsx) -> [useTicketWorkflow.js](D:/FA2026/SBA301/campusfix/frontend/src/features/tickets/hooks/useTicketWorkflow.js) -> [TicketAssignmentService.java](D:/FA2026/SBA301/campusfix/backend/src/main/java/com/nexora/ticket/service/TicketAssignmentService.java) (`review`, `assign`, `lockedTicket`) -> [TechnicianEligibilityService.java](D:/FA2026/SBA301/campusfix/backend/src/main/java/com/nexora/ticket/service/TechnicianEligibilityService.java).

**Review:** Manager bấm xem xét -> gửi `{version}` đến `POST /api/v1/tickets/{id}/review` -> kiểm Manager/Admin -> khóa Ticket -> kiểm version và contract -> đổi UNDER_REVIEW + lưu BEGIN_REVIEW history -> flush -> trả status/version; chưa có assignment.

**Assign, trace 8 bước:**

1. Mở dialog, giữ snapshot phiếu và version tại thời điểm xác nhận.
2. Query `/eligible-technicians`; người dùng xem ứng viên và lý do bị chặn. Việc đọc danh sách chưa giữ chỗ capacity.
3. Chọn người, submit `{version, technicianId}` đến `POST /api/v1/tickets/{id}/assign`.
4. Backend kiểm role, khóa Ticket, kiểm version/status và chưa có active assignment.
5. Khóa profile đích, đọc/kiểm lại user, role, available, capacity, skill và coverage.
6. Tạo assignment và chuyển Ticket sang ASSIGNED, ghi status history trong transaction.
7. Flush trước khi tạo response để DTO có version mới. Code hiện có phát assignment notification event; phần notification nghiệp vụ do Oanh tích hợp.
8. UI nhận thành công -> invalidate tickets/technicians/dashboard -> query hoạt động tải lại, hiển thị người được giao.

**Nói mẫu:** “Danh sách ứng viên chỉ là dữ liệu tại lúc mở dialog. Khi bấm xác nhận, người đó có thể vừa nhận thêm việc, nên backend kiểm lại trong transaction. Em khóa phiếu để hai người quản lý không sửa chồng nhau và khóa profile để các phiếu khác nhau không cùng chiếm suất cuối của một technician.”

**Lỗi / lý do / đổi yêu cầu:** 409 là version cũ, cần tải lại và xác nhận; 422 là sai điều kiện nghiệp vụ/ứng viên không còn hợp lệ, dialog tải lại ứng viên và bỏ lựa chọn cũ. Nếu thay capacity rule, cần sửa cả đường cập nhật cấu hình lẫn eligibility và test hai request tranh suất. Thêm override cần policy/permission/audit/test cụ thể; danh sách hằng UI không chứng minh backend đã cho override.

### Việc 8. Đổi kỹ thuật viên an toàn - UC26, nên ưu tiên bảo vệ

**Bạn làm:** API/UI reassign, request/reason, cập nhật assignment/history/version và migration V12; commit `13e9c00`.

**Mở:** [TicketAssignmentService.java](D:/FA2026/SBA301/campusfix/backend/src/main/java/com/nexora/ticket/service/TicketAssignmentService.java), hàm `reassign`; [V12__extend_assignment_end_reason.sql](D:/FA2026/SBA301/campusfix/backend/src/main/resources/db/migration/V12__extend_assignment_end_reason.sql).

**Đầu vào:** `POST /api/v1/tickets/{id}/reassign`, body `{version, technicianId, reason}`. Reason sau trim dài 1-1000 ký tự. Chỉ Manager/Admin, phiếu ASSIGNED, có active assignment, chọn người khác và đủ eligibility.

**Luồng:** UI gửi snapshot -> kiểm role -> khóa Ticket và kiểm version/contract -> lấy assignment cũ -> loại cùng technician -> khóa profile đích/kiểm eligibility -> `current.end(now, reason)` -> `assignmentRepository.flush()` -> insert replacement -> `ticket.touch(now)` -> history ASSIGNED -> ASSIGNED, action REASSIGN -> flush -> DTO có assignment/version mới -> UI refresh.

**Giải thích bằng ví dụ:** “Phiếu máy chiếu đang giao A nhưng A chưa bắt đầu. Quản lý chọn B và nhập lý do. Em đánh dấu phân công A đã kết thúc rồi tạo phân công B trong cùng transaction, nên vẫn truy được A từng được giao. Nếu bước sau lỗi thì toàn bộ thay đổi SQL được rollback.”

**Ba câu phải giải thích được:**

- `flush` giữa end và insert để DB thấy assignment cũ không còn active trước khi tạo bản mới, tránh vi phạm unique active assignment. Flush chưa phải commit.
- `touch` làm Ticket thay đổi dù status giữ ASSIGNED, để `@Version` tăng và client khác phát hiện dữ liệu cũ.
- Người A vẫn có quyền đọc lịch sử theo visibility; A không còn trong My Work hiện tại và không được start vì không còn là active assignee.

**Lỗi / đổi yêu cầu:** hai reassign cạnh tranh phải có một replacement hợp lệ và request dùng version cũ nhận lỗi. Nếu start thắng trước, trạng thái đã IN_PROGRESS và reassign hiện không được phép. Muốn reassign lúc IN_PROGRESS phải quyết định bàn giao log, ảnh, acceptedAt, workload, trách nhiệm người cũ; sửa contract/service/UI và tests, không chỉ thêm một status vào mảng.

**Mở test chứng minh:** [TicketActionApiContract.java](D:/FA2026/SBA301/campusfix/backend/src/test/java/com/nexora/ticket/testsupport/TicketActionApiContract.java), tìm `reassignFailureRollsBackEvenAfterTheOldAssignmentHasFlushed`, `reassignAndStartSerializeInBothOrders`, `reassignmentAndAssignmentCannotConsumeTheSameLastCapacitySlot`. Đọc setup -> hành động/cạnh tranh -> assertion. Đây là test source, chưa phải kết quả chạy mới.

### Việc 9. My Work, start, log và resolve - phần UI của bạn

**Bạn làm:** My Work, TechnicianWorkPanel, hooks/client/validation và tích hợp (`5d831a5`, `3129613`, phần ảnh `18a0219`). Backend assigned/start/log/resolve của Oanh; bạn cần hiểu luồng tích hợp để giải thích.

**Mở:** [MyWorkPage.jsx](D:/FA2026/SBA301/campusfix/frontend/src/features/tickets/pages/MyWorkPage.jsx) -> [TechnicianWorkPanel.jsx](D:/FA2026/SBA301/campusfix/frontend/src/features/tickets/components/TechnicianWorkPanel.jsx) -> [useTechnicianWork.js](D:/FA2026/SBA301/campusfix/frontend/src/features/tickets/hooks/useTechnicianWork.js) -> [technicianWork.js](D:/FA2026/SBA301/campusfix/frontend/src/features/tickets/constants/technicianWork.js).

**My Work:** `useAssignedTickets` -> `GET /api/v1/technicians/me/assigned-tickets` -> backend lọc active assignment của user ở ASSIGNED/IN_PROGRESS -> UI list. Khác Tickets chung: không liệt kê việc chỉ từng được giao trong lịch sử.

**Start:** current technician bấm bắt đầu -> gửi version -> `POST /tickets/{id}/start` dưới prefix `/api/v1` -> backend kiểm role/version/active assignee/status -> đổi IN_PROGRESS, ghi acceptedAt/history -> UI refresh.

**Log:** nhập log type/content và dữ liệu thời gian -> client validation -> `POST /tickets/{id}/work-logs` với version -> backend kiểm current assignee/IN_PROGRESS -> lưu WorkLog, touch Ticket -> trả version mới -> refresh log/detail. `GET /tickets/{id}/work-logs` là đường đọc riêng.

**Resolve:** chọn outcome và summary -> `POST /tickets/{id}/resolve` với version -> backend kiểm current assignee/IN_PROGRESS và có ít nhất một log đã lưu -> lưu resolution, chuyển RESOLVED, kết thúc assignment, ghi history -> UI cập nhật, phiếu ra khỏi My Work. Ảnh kết quả là tùy chọn trong flow hiện tại.

**Nói mẫu:** “Em làm giao diện để technician làm đúng thứ tự: bắt đầu, ghi nhật ký, bổ sung ảnh nếu có rồi hoàn tất. UI kiểm người được giao và trạng thái để hiện thao tác phù hợp. Backend của Oanh kiểm lại các điều kiện, nên gọi API trực tiếp cũng không vượt được quyền.”

**Lỗi / lý do / đổi yêu cầu:** pending chặn submit lặp; mutation không tự retry; xử lý 403/404/409/422 và refresh thích hợp. Muốn bắt buộc ảnh khi resolve cần kiểm `WORK_RESULT` ở backend resolve, đồng bộ UI và tests. Muốn log panel cho Requester/Manager phải bổ sung UI: API đọc log đã có visibility nhưng panel hiện render cho Technician.

### Việc 10. Upload ảnh kết quả và xem/tải ảnh - UC24/39/40

**Bạn làm:** preview/download (`f615480`); upload WORK_RESULT thật và UI (`18a0219`). Dùng lại storage/validator/cleanup; content endpoint của Thái, ảnh đầu vào khi tạo phiếu của Thoại Thanh.

**Mở:** [ticketApi.js](D:/FA2026/SBA301/campusfix/frontend/src/features/tickets/api/ticketApi.js) (`uploadWorkResult`, `attachmentContent`) -> [TicketAttachmentUploadController.java](D:/FA2026/SBA301/campusfix/backend/src/main/java/com/nexora/ticket/controller/TicketAttachmentUploadController.java) -> [TicketAttachmentUploadService.java](D:/FA2026/SBA301/campusfix/backend/src/main/java/com/nexora/ticket/service/TicketAttachmentUploadService.java) -> [TicketAttachmentPreview.jsx](D:/FA2026/SBA301/campusfix/frontend/src/features/tickets/components/TicketAttachmentPreview.jsx).

**Upload:** chọn ảnh -> client kiểm file -> `FormData`: metadata `{attachmentType: 'WORK_RESULT'}` + các part `files` -> fetch gửi Bearer token đến `POST /api/v1/tickets/{id}/attachments` -> controller kiểm multipart -> service khóa Ticket -> kiểm visibility, TECHNICIAN, current assignee, IN_PROGRESS -> kiểm toàn batch trước khi ghi -> lưu file, đăng ký xóa khi rollback -> lưu TicketAttachment metadata -> flush -> trả metadata -> UI refresh sau thành công.

**Giới hạn:** mỗi batch 1-5 JPEG/PNG, tối đa 5 MiB/file; kiểm signature chứ không chỉ tin đuôi file/MIME. Không khẳng định tối đa 5 ảnh suốt đời phiếu. Upload không yêu cầu expected version, không đổi Ticket status/version trong flow hiện tại; vẫn khóa Ticket để serialize với resolve/assignment changes.

**Xem/tải:** click metadata -> content API có kiểm quyền -> client lấy arraybuffer, tạo Blob -> object URL -> hiển thị ảnh. Download dùng URL ảnh đã lấy và tên gốc; không có request download riêng. Đóng modal thì revoke object URL; trạng thái loading/error có retry và chưa cho download.

**Nói mẫu:** “Em kiểm toàn bộ batch trước khi lưu để tránh nhận một phần do file không hợp lệ. File thật lưu private, SQL chỉ giữ metadata. Nếu SQL rollback, cleanup xóa file của batch. Khi xem ảnh, người dùng đi qua API có kiểm quyền; UI không nhận đường dẫn storage trực tiếp.”

**Lỗi / lý do / đổi yêu cầu:** nếu file sau lưu lỗi, SQL rollback và cleanup bù cho các file đã ghi. Đây chưa phải transaction nguyên tử giữa DB và filesystem; crash có thể cần cơ chế đối soát. Upload lỗi giữ ảnh đã chọn; mất response chưa chứng minh server chưa lưu, nên không tự retry mutation. Muốn thêm PDF/HEIC hoặc tăng size phải sửa validator/signature, server limits, UI accept/preview và tests.

**Test nguồn:** [TicketAttachmentUploadApiContract.java](D:/FA2026/SBA301/campusfix/backend/src/test/java/com/nexora/ticket/testsupport/TicketAttachmentUploadApiContract.java), tìm `validatesEntireBatchBeforeStorageAndAcceptsExactSizeLimit`, `cleansOnlyThisBatchOnStorageOrPersistenceFailure`, `uploadHoldsTicketLockUntilFilesAndMetadataCommit`.

### Việc 11. Reporter xác nhận đóng phiếu - UC25

**Bạn làm:** hoàn thiện close backend/UI, owner nhiều role và scope API thật; commit `3129613`. Oanh có close nền ban đầu trong `86ccdab`.

**Mở:** [ticketWorkflow.js](D:/FA2026/SBA301/campusfix/frontend/src/features/tickets/constants/ticketWorkflow.js), hàm `isTicketOwner`/`availableTicketActions`; [TicketAssignmentService.java](D:/FA2026/SBA301/campusfix/backend/src/main/java/com/nexora/ticket/service/TicketAssignmentService.java), hàm `close`.

**Luồng:** reporter đọc kết quả -> bấm đóng, gửi `{version, reason?}` đến `POST /api/v1/tickets/{id}/close` -> backend khóa Ticket -> kiểm visibility -> bắt buộc có REQUESTER và reporter ID trùng user -> kiểm version -> contract yêu cầu RESOLVED -> chặn còn active assignment -> `ticket.close(now)` -> lưu CLOSE history + reason tùy chọn -> flush -> DTO CLOSED/version mới -> invalidate UI.

**Nói mẫu:** “Resolve là kỹ thuật viên báo đã kết thúc xử lý; close là chính người báo xác nhận. Em kiểm quan hệ reporter bên cạnh role REQUESTER. Một người vừa Manager vừa Requester vẫn đóng được phiếu do chính họ báo, nhưng Manager không được đóng thay người khác bằng API close này.”

**Lỗi / lý do / đổi yêu cầu:** stale trả 409; sai owner/role trả 403 khi đã qua visibility; ngoài visibility trả 404; sai state/còn active assignment là lỗi nghiệp vụ. Close giữ resolution đã lưu, không tự kết thúc assignment còn treo. Reason đóng phiếu không đồng nghĩa module feedback đã bật. Muốn Manager force-close cần action/policy/lý do/history/UI/test riêng.

### Việc 12. Refactor, tích hợp, branding và tài liệu

**Bạn làm:** refactor read/auth/options/mapper (`cf0aa38`), sửa enum mapping (`d69667f`), branding (`9738eb9`), tích hợp các PR và tổng hợp báo cáo/slide (`5cd03ec`, `9f3149c`). Merge chứng minh hoạt động tích hợp; muốn khẳng định đã review hay giải quyết conflict cụ thể cần thêm diff/comment tương ứng.

**Luồng giải thích refactor:** UI gọi API -> service lấy current user qua điểm dùng chung -> repository lấy dữ liệu cần thiết -> mapper tạo DTO. So diff trước/sau để chỉ đoạn lặp/đường gọi được thay thế và contract cần giữ.

**Nói mẫu:** “Ngoài chức năng, em tổng hợp giao diện và bàn giao. Khi refactor em giữ hành vi API, tách trách nhiệm rõ để phần đọc, mapping và kiểm danh tính dễ theo dõi. Khi tích hợp em đối chiếu UI có endpoint thật và quyền/state tương ứng; các phần chưa có runtime thì để ngoài demo.”

**Đổi yêu cầu / kiểm chứng:** sửa shared API hoặc mapper cần kiểm các màn hình dùng chung, không chỉ một UC. Branding là đóng góp UI; không dùng để thay minh chứng nghiệp vụ. Report/slide phải cập nhật theo source hiện tại; schema và seed chưa commit cần kiểm lại trước buổi demo. Không nhận E2E Playwright đã hoàn thành chỉ vì issue #91 đóng: checkout hiện chưa có suite/config xác minh tương ứng.

## 6. Kịch bản thuyết trình và demo

### Phần nói của Thành, khoảng 2-3 phút tùy phân công nhóm

Phân công đề xuất hiện tại trong [Nexora_Final_Outline.md](D:/FA2026/SBA301/campusfix/docs/Nexora_Final_Outline.md): bạn nói slide 1, 2 và 7. Cần thống nhất với nhóm trước buổi trình bày.

| Phần | Nội dung nên nói |
|---|---|
| Giới thiệu, 20-30 giây | Nexora giải quyết báo cáo và điều phối sự cố campus; 4 actor là Requester, Technician, Manager, Admin |
| Bài toán/giải pháp, 40-50 giây | Thông tin sự cố và người chịu trách nhiệm cần được theo dõi tập trung; minh họa phiếu máy chiếu đi từ báo lỗi đến xác nhận đóng |
| Điểm kỹ thuật, 60-90 giây | Dùng một ví dụ reassign: giữ lịch sử, một assignment active, transaction/flush, version; nói rõ phần mình và phần phối hợp |

Trong phần nói nhóm không đọc tên từng class. Khi giảng viên hỏi code, mới mở entry point rồi trace theo các thẻ trên.

### Demo nhóm khoảng 7 phút trong khung 15 phút gợi ý

PDF đề xuất 4 phút slide, 7 phút demo, 2 phút kết quả/hạn chế, 2 phút chuyển giao/câu hỏi ngắn; đây là gợi ý nếu lớp dùng khung 15 phút. Phần vấn đáp cá nhân bố trí theo lịch giảng viên.

| Thời gian demo dự kiến | Thao tác | Điều cần chứng minh |
|---|---|---|
| 0:00-1:15 | Requester tạo phiếu, mở detail và refresh | Có dữ liệu thật; ghi nhớ số phiếu dùng xuyên suốt; create do đồng đội trình bày |
| 1:15-2:30 | Manager review rồi assign | SUBMITTED -> UNDER_REVIEW -> ASSIGNED; ứng viên có điều kiện, có history |
| 2:30-3:15 | Manager reassign A -> B trước khi start | Có reason; history giữ A, currentAssignment là B; Thành phụ trách giải thích |
| 3:15-5:15 | B start, lưu work log, upload ảnh, resolve | IN_PROGRESS -> RESOLVED; log và ảnh đọc lại được; backend xử lý do Oanh |
| 5:15-6:00 | Reporter xem ảnh/kết quả, close, refresh | RESOLVED -> CLOSED; đúng reporter; dữ liệu còn sau tải lại |
| 6:00-7:00 | Chọn một lỗi phù hợp; report/notification nếu kịp | Ví dụ chưa lưu log thì resolve bị chặn; nhờ đồng đội trình bày module của họ |

Chuẩn bị sẵn tài khoản theo role và hai technician đủ điều kiện; reassign phải chạy trước start. Dùng hồ sơ trình duyệt/session riêng hoặc đăng xuất rõ khi đổi role. Đối chiếu dữ liệu demo thật trước buổi nói; không giả định tài khoản/phiếu tồn tại chỉ vì có seed script.

Một lỗi demo dễ kiểm soát: thử resolve trước khi lưu log, giải thích backend chặn; lưu log rồi resolve thành công. Nếu dùng stale version, chuẩn bị hai session và luyện trước để không mất thời gian tìm trạng thái.

## 7. Câu hỏi vấn đáp cần luyện

| Câu hỏi | Ý trả lời ngắn, sau đó mở code |
|---|---|
| Em làm những màn hình nghiệp vụ nào? | Ticket list/detail, manager action/assignment dialogs, My Work và TechnicianWorkPanel; nêu phần code cá nhân và phần API phối hợp |
| Vì sao UI kiểm rồi backend còn kiểm? | UI có thể cũ hoặc bị bỏ qua bằng HTTP trực tiếp; backend là nơi thực thi quyền và invariant |
| Version khác lock thế nào? | Version phát hiện client xác nhận trên bản cũ; lock điều phối request ghi đang chạy. Một cái không thay hết vai trò của cái kia |
| Vì sao khóa profile ngoài Ticket? | Hai phiếu khác nhau có hai Ticket lock riêng nhưng cùng tranh capacity của một technician; profile là điểm khóa chung |
| Flush có phải commit không? | Chưa. Nó gửi SQL trong transaction, vẫn rollback được. Reassign cần flush end trước insert; response cần version sau flush |
| Reassign sao không sửa technicianId trên hàng cũ? | Kết thúc hàng cũ và tạo hàng mới để giữ lịch sử ai từng được giao và thời gian/lý do kết thúc |
| Reassign giữ status sao vẫn tăng version? | Người chịu trách nhiệm đã đổi; client cũ phải nhận biết. touch làm Ticket dirty để @Version tăng |
| A bị thay bằng B sao A vẫn đọc được? | Visibility cho lịch sử; write/My Work chỉ dựa active assignment. Quyền đọc và xử lý khác nhau |
| Resolve và close khác gì? | Technician kết thúc xử lý; reporter xác nhận đóng. Resolve đã kết thúc assignment, close không dọn assignment còn treo |
| Ảnh có bắt buộc trước resolve không? | Hiện không; work log đã lưu, outcome và summary mới là điều kiện resolve. Nếu đổi yêu cầu phải chặn ở backend |
| Đổi đuôi file có qua không? | Validator kiểm size, MIME cho phép và signature JPEG/PNG; không chỉ dựa extension. Signature không phải cơ chế quét malware |
| SQL rollback thì ảnh thật ra sao? | Cleanup bù xóa file đã ghi của batch; chưa có atomic transaction xuyên filesystem/SQL hay recovery đầy đủ khi crash |
| Mongo lỗi có rollback SQL không? | Audit AFTER_COMMIT chạy sau SQL đã chốt, nên không rollback SQL; cần outbox nếu muốn đảm bảo retry/recovery |
| Đổi yêu cầu thì em sửa chỗ nào? | Nêu theo lớp: rule/model/migration nếu cần -> DTO/service/controller -> UI/hook -> test đúng quyền/state/concurrency -> cập nhật tài liệu |
| Em kiểm thử thế nào? | Chọn test cụ thể, giải thích setup/input/assertion; tách test source, kết quả lịch sử và lần chạy hiện tại |
| Em dùng AI như thế nào? | Nói đúng phần có AI hỗ trợ, cách đọc/kiểm tra/chỉnh sửa và kiểm chứng; tự trace và giải thích code mình nhận trách nhiệm |

Khi chưa chắc: “Trong source em đang mở, điều kiện này nằm ở ...; em sẽ kiểm tra thêm ... trước khi kết luận.” Tránh suy đoán kết quả test, hành vi runtime hoặc công việc của đồng đội.

## 8. Git evidence và kiểm thử mang vào buổi bảo vệ

### Ba bằng chứng nên mở nhanh

| Luồng | Chuỗi truy vết mẫu | Chứng cứ cần chỉ |
|---|---|---|
| UC26 reassign | UC26 -> NEX-051 / issue #92 -> Thành -> `13e9c00` -> `reassign` + V12 -> test rollback/race | Diff source thực tế, history và một active assignment |
| UC24 ảnh kết quả | UC24 -> NEX-050 / issue #88 -> Thành -> `18a0219` -> upload service/client/UI -> upload contract tests | Kiểm quyền, validation toàn batch, rollback cleanup |
| UC22/23 review/assign | UC22/23 -> NEX-047 / issue #79 -> Thành gia cố cùng nền Huy -> `429218b` -> service/eligibility/UI -> action contract tests | Kiểm version, khóa Ticket/profile, eligibility lúc ghi |

Các mã task/issue là mapping từ bộ evidence cá nhân hiện có, đã đối chiếu với patch local; lần soạn này chưa kiểm lại trạng thái online của issue/PR. Không biến mã task thành UC ID. Khi giảng viên yêu cầu iteration/deadline, mở backlog đã thống nhất với nhóm thay vì tự gán ngày từ commit.

Các lệnh chỉ đọc, chạy tại root repo:

```powershell
git log HEAD --no-merges --author='phanthanh19112005@gmail.com' --format='%h | %ad | %s' --date=short
git show --stat 13e9c00
git diff '13e9c00^' 13e9c00 -- backend/src/main/java/com/nexora/ticket/service/TicketAssignmentService.java
git show --stat 18a0219
git show --stat 429218b
```

### Cách trình bày kiểm thử đúng bằng chứng

Repo có [TESTING_MATRIX.md](D:/FA2026/SBA301/campusfix/docs/TESTING_MATRIX.md): 50 tiêu chí là **static review có implementation**, không phải 50 test đã chạy pass. Không đọc con số này thành runtime pass rate. Các kết quả lịch sử trong tài liệu cũng cần nêu đúng baseline/ngày.

Để hoàn tất trước buổi bảo vệ, chạy trên phiên bản sẽ demo/nộp và ghi command, commit + thay đổi chưa commit nếu có, môi trường, thời gian, passed/failed/skipped, log hoặc screenshot. Các lệnh dự án hướng dẫn:

```powershell
# Tại D:\FA2026\SBA301\campusfix\backend
.\mvnw.cmd verify

# Tại D:\FA2026\SBA301\campusfix\frontend
npm run lint
npm run test -- --maxWorkers=2
npm run build
```

SQL Server/MongoDB integration suites có yêu cầu Docker/opt-in; kiểm cấu hình suite trước khi chạy. H2 test không thay đầy đủ kiểm tra filtered index/locking SQL Server. Sự tồn tại của test source không chứng minh suite đã được thực thi. Sổ tay này chưa ghi nhận một lần chạy mới.

## 9. Checklist Final và giới hạn cần nói rõ

- [ ] Report có overview, requirements/UC/planning, design, implementation/contribution, process/Git, testing/results, conclusion/future improvements. Hướng dẫn gợi ý khoảng 12-18 trang chính, không chấm theo độ dài.
- [ ] Slides ngắn, khoảng 8-10 theo gợi ý, có kiến trúc React/Spring Boot thực tế, phân công và kết quả/giới hạn; xác nhận ai nói từng phần.
- [ ] Backlog có UC ID, task ID, iteration, owner, deadline và trạng thái thực tế; mỗi chức năng truy được UC -> iteration -> owner -> source -> Git -> test/result.
- [ ] Chỉ rõ tối thiểu hai màn hình có nghiệp vụ thực chất do mình phụ trách trong toàn dự án, đồng thời chứng minh bằng patch của mình.
- [ ] Mở được commit/file thật. Chuẩn bị 3 đường dẫn service reassign, upload, read detail và test tương ứng; không cần dán nhiều code vào slide.
- [ ] Có build/run instructions, ứng dụng chạy và dữ liệu thật; luyện demo đủ happy path và một error path.
- [ ] Ghi kết quả test trên phiên bản demo/nộp, phân biệt pass/failed/skipped và static review; chưa có bằng chứng thì ghi chưa xác minh.
- [ ] Chuẩn bị một lỗi/refactor của mình, cách tìm nguyên nhân, diff sửa, kiểm chứng và một câu hỏi change impact.
- [ ] Có ownership/teamwork evidence và AI Assistance Log phản ánh đúng phần AI hỗ trợ, cách kiểm tra/chỉnh sửa.
- [ ] Xác nhận MSSV, phân công nói và giới hạn tính năng với nhóm trước khi nộp.

**Giới hạn nói thẳng khi được hỏi:** comments/feedback và các action đã nêu đang tắt; unassign chưa có API thực thi; chưa có durable outbox/transaction phân tán SQL-Mongo-file; local file storage có giới hạn phục hồi; chưa xác minh E2E Playwright trong checkout. SLA field/deadline không tự chứng minh đã có SLA engine hoàn chỉnh. Không nhận auth, create-ticket, dashboard/report hoặc toàn bộ notification là code riêng của mình.

**Thứ tự luyện cá nhân đề xuất:** 60 giây giới thiệu -> 90 giây assign -> 90 giây reassign -> 90 giây upload -> 60 giây close -> 60 giây read/visibility. Sau mỗi luồng, tự trả lời: “Nếu bỏ điều kiện quan trọng này thì dữ liệu sai thế nào?” và “Nếu yêu cầu đổi thì sửa ở đâu?”.
