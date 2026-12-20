# Phân tích đóng góp theo module và tính năng — Nexora

Ngày đối chiếu: 09/11/2026. Nguồn: checkout local nhánh `develop`, HEAD `9f3149cc25f75df6ce8ceb7057ad0f53e7ae8c17`, lịch sử commit không merge, diff và blame. Không fetch GitHub, không chạy lại test. Các file tài liệu cá nhân đang sửa trong working tree không bị thay đổi bởi phân tích này.

## 1. Phương pháp và giới hạn

- Xác định đóng góp theo patch thực tế; không xem người merge là người viết toàn bộ PR.
- Gộp danh tính theo email, không đếm các tên Git khác nhau thành nhiều thành viên.
- Một tính năng có nhiều người tham gia được chia theo các phần: persistence, API, UI, kiểm tra nghiệp vụ, tích hợp, kiểm thử.
- Phần nền tảng, kiểm thử chung, sửa lỗi liên module, chuẩn hóa UI và tài liệu có được ghi nhận.
- Một patch lặp không được tính thành hai giao phẩm. Stash, nhánh chưa tích hợp và số dòng dữ liệu/tài liệu không được dùng để tăng điểm chức năng.
- Git cho biết code được ghi nhận dưới tên ai, không chứng minh toàn bộ công sức thực tế. Pair programming, họp, hỗ trợ, viết đặc tả, kiểm thử thủ công và tác giả gốc của code được chuyển qua tài khoản khác cần nhóm xác nhận thêm.
- Bảng ownership bên dưới là kết quả đối chiếu kỹ thuật. Bảng 100 điểm ở mục 4 là **mô hình đề xuất**, không phải tỷ lệ khách quan được Git đo, số giờ làm việc hay điểm giảng viên.

## 2. Bản đồ module và phần làm chung

| Module / tính năng | Phần đóng góp xác minh được | Commit tiêu biểu |
|---|---|---|
| Nền tảng dự án, database, cấu hình | **Tuấn Thành:** khởi tạo monorepo, cấu trúc backend/frontend, chuyển SQL Server và JavaScript, schema/migration, Compose/MongoDB, audit/document foundation. **Quốc Thái:** chuẩn hóa API errors, pagination, validation tham số và shared test fixtures. | Thành: `4ad7654`, `e173198`, `cc4830d`, `3f26cfe`, `94ccab1`, `c76bb07`; Thái: `b0af892`, `e84cf7a` |
| Identity, đăng nhập, session, quản trị người dùng | **Tuấn Thành:** AppUser/Role/UserRole persistence và chỉnh current-user validation về sau. **Huy:** JWT/security foundation, auth context, current-user/session, login UI, admin users/roles/status API và UI. **Oanh:** login API, BCrypt/JWT issuance và phần security/error configuration. **Thái:** route guards, navigation và trạng thái lỗi phiên trong đợt tích hợp UI. | Thành: `9368bfe`, `cf0aa38`; Huy: `24b8c07`, `00d6186`, `01e6c74`, `e69804e`, `e00f75d`; Oanh: `5710a1e`, `b14261a`; Thái: `a7ecfdc` |
| Quản lý kỹ thuật viên, skills, service areas, capacity | **Tuấn Thành:** persistence TechnicianProfile/Skill và quan hệ kỹ năng/khu vực. **Huy:** API quản trị/cấu hình, danh sách phân trang/lọc, UI list/detail/configuration, hồ sơ bản thân và sửa điều hướng. | Thành: `0c0d2ef`; Huy: `01e6c74`, `c0185d3`, `ccbdb8f`, `e00f75d` |
| Địa điểm và loại thiết bị | **Thoại Thanh:** entity/repository và persistence tests. **Oanh:** CRUD API. **UI:** có cùng patch dưới tên Huy và Oanh; ghi nhận một giao phẩm, ownership gốc chưa chốt. | Thoại Thanh: `c3a8b09`; Oanh: `b255e5b`; UI: Huy `04f2714`, Oanh `865b93c` |
| Tài sản và lịch sử trạng thái | **Oanh:** persistence, CRUD API, status lifecycle/history, UI danh sách/chi tiết/tạo/sửa/trạng thái. **Thái:** sửa mapping enum lịch sử tài sản cho SQL Server. | Oanh: `4e02719`, `f904c5c`, `3f9117a`/`92fe36e`; Thái: `c9ad517`/`90f766e` |
| Danh mục sự cố, form động, SLA persistence | **Oanh:** category/form/field/option và SLA entities/repositories. **Thoại Thanh:** category/reference APIs, form designer, version/publish, preview tiếng Việt, draft safeguards, validation và tests. Chưa coi SLA persistence là một SLA engine hoàn chỉnh. | Oanh: `7064c96`; Thoại Thanh: `d0e3fe8`, `eb03f20`, `a57c8a6` |
| Tạo ticket và dữ liệu đầu vào | **Tuấn Thành:** ticket core/supporting persistence. **Thoại Thanh:** UI create/preview, multipart create API, form submission validation, xử lý dữ liệu ngày/giờ/số và Unicode blank. **Oanh:** eligible-assets query và location/asset selectors. **Thái:** cấp ticket number bằng SQL Server sequence. | Thành: `45aee8d`, `ee11d14`; Thoại Thanh: `4ca64a0`, `c0e5d33`, `4fb7f65`, `a57c8a6`, `b8dfd67`; Oanh: `ae08b04`, `779f53d`; Thái: `22722cd` |
| Danh sách, chi tiết và tìm kiếm ticket | **Tuấn Thành:** read API, visibility theo role/người dùng, filters/DTO, list/detail UI, refactor và tích hợp detail. **Thoại Thanh:** keyword search theo số phiếu/tiêu đề, từ API đến UI. **Thái:** bổ sung tích hợp phần attachment trên ticket detail. | Thành: `1d4d54d`, `cf0aa38`, `f615480`; Thoại Thanh: `e572384`; Thái: `cf08221` |
| Review, assign và reassign | **Huy:** eligible-technicians và assign ban đầu, kiểm skill/service area/capacity. **Tuấn Thành:** workflow contract, manager UI, review, gia cố assign với lock/version và eligibility lúc ghi, reassign kèm reason/history. Đây là chức năng phối hợp, không thuộc riêng người sửa cuối. | Huy: `1b247a2`; Thành: `d69667f`, `dfcfa40`, `429218b`, `13e9c00` |
| My Work, start, work logs, resolve và close | **Tuấn Thành:** My Work/TechnicianWorkPanel và UI tích hợp; sửa và hoàn thiện reporter-close flow, quyền/state/version và scope API thật. **Oanh:** assigned-tickets/start API, work logs/resolve API, close ban đầu và một phần tích hợp UI/hooks. Close là phần Oanh khởi tạo rồi Thành chỉnh tiếp. | Thành: `5d831a5`, `3129613`; Oanh: `1119e63`, `86ccdab` |
| Ảnh đính kèm và ảnh kết quả | **Thái:** private local storage, transaction cleanup foundation và authorized attachment-content API. **Thoại Thanh:** ảnh lúc tạo ticket, file validation/cleanup và multipart integration. **Tuấn Thành:** preview/download UI và WORK_RESULT upload thật, batch validation/quyền/cleanup, UI technician. | Thái: `212580e`, `cf08221`; Thoại Thanh: `4fb7f65`, `a57c8a6`; Thành: `f615480`, `18a0219` |
| Dashboard, điều hướng, báo cáo và CSV | **Thái:** dashboard contract/shell/UI, metrics theo role, shared navigation/route integration; report theo kỳ và CSV export. Scaffold dashboard ban đầu không được xem là dashboard nghiệp vụ hoàn chỉnh. | `6b7c84f`, `803789f`, `a7ecfdc`, `8353e92`, `d4da212` |
| Thông báo trong ứng dụng | **Tuấn Thành:** Mongo notification document/repository/service foundation. **Oanh:** business events assigned/resolved, listener, dedup/retry, list/unread/mark-read API, bell/dropdown/UI và sửa tiếp. | Thành: `c76bb07`; Oanh: `d3dc91a`, `062b29e` |
| Công việc chung: QA, tích hợp, UI, tài liệu và demo | **Tuấn Thành:** nhiều merge PR, đồng bộ branding/palette, demo seed/bootstrap, tổng hợp báo cáo/slide/testing matrix. **Thái:** shared test fixtures/contracts, UI acceptance/navigation. **Huy:** auth/API tests và bộ regression Postman. **Oanh, Thoại Thanh:** tests và tài liệu đi kèm module của mình. Không suy từ merge rằng đã review kỹ hay tự giải quyết conflict. | Thành: `9738eb9`, `5cd03ec`, `9f3149c`; Thái: `e84cf7a`, `a7ecfdc`; Huy: `72e9725`, `a7fe09e`; các commit module ở trên |

### Các chuỗi phối hợp tiêu biểu

1. **Tạo ticket:** persistence của Thành → category/form của Oanh + Thoại Thanh → selectors của Oanh → sequence của Thái → create API/UI/validation của Thoại Thanh.
2. **Phân công:** workforce persistence của Thành → workforce APIs/UI và eligibility ban đầu của Huy → manager UI/review/lock/version/reassign của Thành.
3. **Xử lý và đóng:** technician UI của Thành → start/log/resolve và close ban đầu của Oanh → reporter-close và tích hợp API thật của Thành.
4. **Ảnh:** private storage của Thái → ảnh đầu vào/validation của Thoại Thanh → content endpoint của Thái → preview và ảnh kết quả của Thành.
5. **Notification:** Mongo foundation của Thành → event/listener/API/UI của Oanh.
6. **Bàn giao:** tests tại từng module → shared fixtures/UI acceptance của Thái + regression Postman của Huy → tổng hợp demo/báo cáo/slide của Thành. Việc trình bày slide chỉ là phân công trong tài liệu, chưa chứng minh đã thực hiện buổi trình bày.

## 3. Bằng chứng trùng và phần chưa được tính hoàn thiện

So sánh `git show <commit> --pretty=format:` qua `git patch-id --stable`:

| Commit | Kết quả | Cách xử lý |
|---|---|---|
| Huy `04f2714` và Oanh `865b93c` | Patch ID cùng `6c28bec36a377bce6616341cc513387cbcc93153` | UI địa điểm/loại thiết bị tính một lần. Chưa chốt tác giả gốc từ Git; thời gian commit sớm hơn cũng chưa đủ chứng minh ai thực sự viết. |
| Oanh `3f9117a` và `92fe36e` | Patch ID cùng `3bc459914ba6c2ea8462b77721bbf22f929dc5a9` | Asset UI tính một lần. |
| Thái `c9ad517` và `90f766e` | Patch ID cùng `dc26400997aa2b54da7ff02257643217fcb40f65` | Asset history mapping fix tính một lần. |

Các chức năng `comments`, `feedback`, `reject`, `cancel`, `unassign`, `reopen`, `forceClose` đang tắt trong `frontend/src/shared/config/demoScope.js`. Code nền/UI/mock có thể là công sức đã làm, nhưng không chấm như tính năng chạy đầy đủ. Bộ Postman là giao phẩm kiểm thử có trong Git; chưa chạy lại nên không tuyên bố toàn bộ suite pass. Tương tự, sự tồn tại của test source không chứng minh test đã pass ở checkout hiện tại.

## 4. Phương án quy đổi 100 điểm theo khối lượng và độ phức tạp

**Đây là lựa chọn trọng số để nhóm tham khảo, không phải kết quả đo khách quan.** Mỗi module nhận một ngân sách điểm theo phạm vi, độ khó nghiệp vụ và trách nhiệm tích hợp. Các phần bên trong được chia cho người có patch tương ứng. Không nhân thêm điểm chỉ vì một module khác sử dụng lại code đó.

Ví dụ: nhóm tạo ticket có 10 điểm: 1 persistence của Thành; 1 selectors/eligible-assets của Oanh; 1 sequence của Thái; 7 cho UI/API/validation do Thoại Thanh thực hiện. Riêng storage/ảnh được chấm ở hàng ảnh; không chấm lại toàn bộ storage vào hàng tạo ticket.

Ở hàng địa điểm/loại thiết bị, 5 điểm được chia: persistence 1 cho Thoại Thanh; CRUD API 2 cho Oanh; UI 2 **tạm chia đều** cho Huy/Oanh vì patch trùng. Đây là giả định phân bổ chưa xác minh. Nếu xác nhận UI hoàn toàn do một người làm, chuyển 1 điểm từ người còn lại sang tác giả được xác nhận, tổng nhóm vẫn là 100.

Tests của từng tính năng được tính trong điểm module. Hàng QA chung chỉ tính shared fixtures, regression liên module, tích hợp, branding và bàn giao; không cộng lại toàn bộ unit/integration tests.

| Module / nhóm việc | Quỹ điểm | Tuấn Thành | Oanh | Huy | Quốc Thái | Thoại Thanh |
|---|---:|---:|---:|---:|---:|---:|
| Nền tảng, kiến trúc, DB | 10 | 8 | 0 | 0 | 2 | 0 |
| Đăng nhập, phiên, quản trị user | 9 | 1 | 2 | 5,5 | 0,5 | 0 |
| Quản lý kỹ thuật viên | 8 | 1,5 | 0 | 6,5 | 0 | 0 |
| Địa điểm, loại thiết bị | 5 | 0 | 3 | 1 | 0 | 1 |
| Tài sản, lịch sử trạng thái | 6 | 0 | 5,5 | 0 | 0,5 | 0 |
| Danh mục, form động, SLA persistence | 9 | 0 | 2 | 0 | 0 | 7 |
| Tạo ticket và validation | 10 | 1 | 1 | 0 | 1 | 7 |
| Đọc ticket, chi tiết, tìm kiếm | 6 | 4,5 | 0 | 0 | 0,5 | 1 |
| Review, assign, reassign | 9 | 6,5 | 0 | 2,5 | 0 | 0 |
| My Work, start, log, resolve, close | 8 | 3 | 5 | 0 | 0 | 0 |
| Hạ tầng và luồng ảnh | 5 | 2 | 0 | 0 | 2 | 1 |
| Dashboard, báo cáo, CSV | 6 | 0 | 0 | 0 | 6 | 0 |
| Thông báo trong ứng dụng | 4 | 0,5 | 3,5 | 0 | 0 | 0 |
| QA chung, tích hợp và bàn giao | 5 | 2 | 0,25 | 1,5 | 1 | 0,25 |
| **Tổng** | **100** | **30** | **22,25** | **17** | **13,5** | **17,25** |

Các phần lẻ là hệ quả của mô hình phân điểm, không thể hiện mức đo công sức chính xác đến 0,25%. Huy và Thoại Thanh được xem là xấp xỉ ngang nhau trong mô hình này. Khi cần bảng phần trăm nguyên cộng đúng 100, có thể dùng: **Tuấn Thành 30%, Oanh 22%, Huy 17%, Quốc Thái 14%, Thoại Thanh 17%**.

Nếu nhóm xác nhận toàn bộ UI địa điểm/loại thiết bị do Huy viết, kết quả thay thành Huy 18%, Oanh 21,25%. Nếu xác nhận toàn bộ do Oanh viết, Huy 16%, Oanh 23,25%. Những số còn lại giữ nguyên trong cùng mô hình trọng số.

## 5. Diễn giải để dùng trong báo cáo

- **Phan Tuấn Thành:** nền tảng kiến trúc/database/Mongo, identity/workforce/ticket persistence, workflow contract; ticket read và UI luồng manager/technician/detail; review, gia cố assignment, reassign, hoàn thiện close, upload kết quả; tích hợp, chuẩn hóa UI, demo và tài liệu bàn giao.
- **Tô Phi Oanh:** asset module, location/equipment CRUD và selectors, category/SLA persistence; login backend; backend xử lý công việc start/log/resolve và close ban đầu; business notification từ backend đến UI.
- **Trần Phan Nhật Huy:** auth/security/session, admin users/roles/status, technician management/configuration, eligibility/assign ban đầu; regression Postman và sửa lỗi profile/redirect. UI location/equipment còn có bằng chứng patch trùng cần xác nhận.
- **Trần Quốc Thái:** shared API contracts/errors/pagination, test fixtures, file storage và authorized content, ticket number sequence, dashboard/role navigation, report theo kỳ và CSV, sửa mapping tương thích SQL Server.
- **Lâm Thoại Thanh:** location/equipment persistence; category/reference APIs và dynamic form designer/version/preview; create-ticket UI/API, multipart, validation form/file và keyword search.

Đề xuất câu ghi báo cáo: “Nhóm đánh giá đóng góp theo phạm vi triển khai module, phần việc phối hợp, độ phức tạp nghiệp vụ và công việc tích hợp/bàn giao. Tỷ lệ đề xuất lần lượt là Tuấn Thành 30%, Oanh 22%, Huy 17%, Quốc Thái 14% và Thoại Thanh 17%. Đây là tỷ lệ theo mô hình đánh giá nội bộ dựa trên Git evidence; nhóm cần xác nhận thêm công việc ngoài Git và ownership của patch UI trùng trước khi chốt.”

## 6. Cách kiểm tra lại

```powershell
git log HEAD --no-merges --format='%h|%an|%ae|%s'
git show --stat 1b247a2
git show 429218b -- backend/src/main/java/com/nexora/ticket/service/TicketAssignmentService.java
git show 86ccdab -- backend/src/main/java/com/nexora/ticket/service/TicketAssignmentService.java
git show 3129613 -- backend/src/main/java/com/nexora/ticket/service/TicketAssignmentService.java
git show --pretty=format: 04f2714 | git patch-id --stable
git show --pretty=format: 865b93c | git patch-id --stable
```

Remote tương ứng: https://github.com/TuanThanh-dev19/Nexora. Có thể mở commit tại `/commit/<SHA>`; các kết luận trong tài liệu này được kiểm tra từ local Git, không tuyên bố đã kiểm tra trạng thái GitHub trực tuyến.
