# Kịch bản quay video cá nhân Checkpoint 1 và 2

**Người trình bày:** Phan Tuấn Thành (`TuanThanh-dev19`)  
**Thời lượng mục tiêu:** 9 phút 45 giây; tuyệt đối dừng trước 10 phút.  
**Phạm vi:** chỉ 4 task Sprint 1 và 3 task Sprint 2 do Thành phụ trách. Video dùng Sprint 1 cho Checkpoint 1 và Sprint 2 cho Checkpoint 2. Đây là video giải thích và chỉ source/Git, **không cần chạy demo ứng dụng** theo hướng dẫn checkpoint.

## Chuẩn bị tab trước khi bấm quay

1. **Chrome tab A:** [Product Backlog, gid 1201240531](https://docs.google.com/spreadsheets/d/15AJcAfaJRjbjWaa99LC5S-Sq339IYSZLbFSf6-FMgfQ/edit?gid=1201240531#gid=1201240531). Bật bộ lọc owner `Phan Tuấn Thành`, nhìn các STT 1, 3, 5, 6, 19, 20, 21. Có thể mở file `Backlog_CP1_CP2.xlsx` thay thế để các link hiển thị cùng chỗ.
2. **Chrome tab B:** [GitHub repository](https://github.com/TuanThanh-dev19/Nexora) và [profile TuanThanh-dev19](https://github.com/TuanThanh-dev19). Đăng nhập account riêng trước khi quay nếu có quyền.
3. **Chrome tab C:** nhóm issue [#9](https://github.com/TuanThanh-dev19/Nexora/issues/9), [#11](https://github.com/TuanThanh-dev19/Nexora/issues/11), [#13](https://github.com/TuanThanh-dev19/Nexora/issues/13), [#14](https://github.com/TuanThanh-dev19/Nexora/issues/14), [#33](https://github.com/TuanThanh-dev19/Nexora/issues/33), [#34](https://github.com/TuanThanh-dev19/Nexora/issues/34), [#35](https://github.com/TuanThanh-dev19/Nexora/issues/35). Tăng zoom trình duyệt để thấy assignee, issue ID và title.
4. **Chrome tab D:** các commit [9368bfe](https://github.com/TuanThanh-dev19/Nexora/commit/9368bfed1282e7d1973a30b26c1a2978ff1b417d), [d69667f](https://github.com/TuanThanh-dev19/Nexora/commit/d69667f18370719066b6a657dc84eadc746f9928), [0c0d2ef](https://github.com/TuanThanh-dev19/Nexora/commit/0c0d2ef83feb1ff7479197b775a0c62d811df124), [45aee8d](https://github.com/TuanThanh-dev19/Nexora/commit/45aee8d9e386dcfa490b3fc6c726e5768a4faa29), [ee11d14](https://github.com/TuanThanh-dev19/Nexora/commit/ee11d141fad2bf2c52a5b6340039550f1ffce15f), [1d4d54d](https://github.com/TuanThanh-dev19/Nexora/commit/1d4d54d6694e4c5c39f57026a9f5881f72dc2e7f). Trên mỗi commit, chỉ phần **author, date, file list/diff**.
5. **Chrome tab E:** dùng các link `github.com/.../blob/<commit SHA>/...` trong từng đoạn kịch bản để mở **code trên GitHub tại đúng commit**. Không mở nút `Code` của nhánh mặc định vì nút đó có thể hiển thị phiên bản khác. Từ tab D, sau khi chỉ author và diff, bấm tên file trong commit hoặc dán link blob vào tab E; kiểm tra URL vẫn chứa đúng SHA trước khi giải thích.
6. Trên màn hình 1920×1080, chữ code cỡ 16–18, tắt notification. Tập thử 1 lần. Nếu cần bù thời gian, rút ngắn thao tác chuyển tab; giữ đủ bảy đoạn giải thích code ở phút 3–9.

## Bảng đọc nhanh trước khi quay

| Sprint | Task / issue | UC liên quan | Commit code cần mở | Đoạn code chính |
| --- | --- | --- | --- | --- |
| 1 | #9 | UC03, UC04 | [9368bfe](https://github.com/TuanThanh-dev19/Nexora/commit/9368bfed1282e7d1973a30b26c1a2978ff1b417d) | `AppUser`, `UserRole` |
| 1 | #11 | UC18, UC23 | [9368bfe](https://github.com/TuanThanh-dev19/Nexora/commit/9368bfed1282e7d1973a30b26c1a2978ff1b417d) | `TicketStatus`, `ticketStatuses.js` |
| 1 | #13 | UC22, UC23, UC36 | [d69667f](https://github.com/TuanThanh-dev19/Nexora/commit/d69667f18370719066b6a657dc84eadc746f9928) | `requireTransition`, `buildTransitions` |
| 1 | #14 | UC05, UC08 | [0c0d2ef](https://github.com/TuanThanh-dev19/Nexora/commit/0c0d2ef83feb1ff7479197b775a0c62d811df124) | `TechnicianProfile`, `TechnicianSkill` |
| 2 | #33 | UC18, UC20 | [45aee8d](https://github.com/TuanThanh-dev19/Nexora/commit/45aee8d9e386dcfa490b3fc6c726e5768a4faa29) | `Ticket` constructor, `requireMatchingFormVersion` |
| 2 | #34 | UC21, UC39 | [ee11d14](https://github.com/TuanThanh-dev19/Nexora/commit/ee11d141fad2bf2c52a5b6340039550f1ffce15f) | `TicketFieldValue`, `TicketAttachment` |
| 2 | #35 | UC19, UC20, UC21 | [1d4d54d](https://github.com/TuanThanh-dev19/Nexora/commit/1d4d54d6694e4c5c39f57026a9f5881f72dc2e7f) | `TicketListQuery`, `TicketSpecifications`, `TicketReadService`, Ticket List/Detail UI |

**Cách đếm:** Sprint 1 có **8 UC khác nhau**: UC03, UC04, UC05, UC08, UC18, UC22, UC23, UC36. Sprint 2 có **5 UC khác nhau**: UC18, UC19, UC20, UC21, UC39. Tổng hai Sprint là **12 UC khác nhau** vì UC18 lặp lại. Đây là số UC **liên quan đến phần được giao**, không phải số UC cá nhân hoàn tất toàn bộ. Trong Sprint 2, #35 có luồng đọc API/UI cho UC19–21; #33 và #34 là persistence hỗ trợ UC18, UC20, UC21, UC39.

## Câu 1 - Bài toán, UC và cách giải quyết

### 00:00–00:20 | Mở đầu và phạm vi

**Mở:** Chrome tab A → hàng STT 1, 3, 5, 6, 19, 20, 21; trỏ cột `Sprint`, `Chủ sở hữu`, `Ngày đến hạn`.  
**Nói:** “Em là Phan Tuấn Thành, GitHub TuanThanh-dev19. Em trình bày đề tài Nexora qua Sprint 1 và 2: số Use Case liên quan, task và commit, sau đó giải thích code em phụ trách. Video tập trung vào source, không demo chạy ứng dụng.”

### 00:20–01:10 | Số Use Case từng Sprint

**Mở:** Excel `Backlog_CP1_CP2.xlsx` sheet `Backlog`, trỏ cột `Sprint`, `UC liên quan`; chuyển sheet `UC Git links` để chỉ từng UC.  
**Nói:** “Sprint 1 em có bốn task liên quan tám UC: UC03 quản lý user, UC04 role, UC05 hồ sơ kỹ thuật viên, UC08 kỹ năng, UC18 tạo Ticket, UC22 review, UC23 phân công và UC36 resolve. Sprint 2 có ba task liên quan năm UC: UC18, UC19 lọc phiếu, UC20 xem danh sách, UC21 xem chi tiết và UC39 xem attachment. Hai Sprint có mười hai UC khác nhau vì UC18 xuất hiện hai lần. Em dùng chữ liên quan: Sprint 1 là nền tảng và contract; Sprint 2 có luồng đọc API/UI cho UC19–21.”

### 01:10–01:50 | Bài toán, giải pháp và kế hoạch

**Mở:** Chrome tab A → các hàng Sprint 1 và 2, trỏ `Chủ sở hữu`, `Ngày đến hạn`, `Trạng thái`; Excel cột `Commit code đầu`.  
**Nói:** “Nexora tập trung sự cố cơ sở vật chất vào Ticket có người báo, địa điểm, trạng thái và lịch sử. Em chọn đi từ entity, enum và contract sang persistence Ticket, rồi API/UI đọc phiếu. SQL Server/JPA giữ quan hệ; formVersion giúp đọc lại form cũ; query ghép quyền trước khi phân trang. Task #9 có commit đầu sau hạn một ngày; sáu task còn lại có commit đúng hoặc trước hạn. Đây là ngày commit minh chứng, không phải ngày nghiệm thu.”

## Câu 2 - Minh chứng Git và vai trò từng file

### 01:50–02:40 | Git của Sprint 1

**Mở:** Chrome tab B → profile `TuanThanh-dev19`; tab A → bốn hàng Sprint 1; tab C → issue #9, #11, #13, #14; tab D → lần lượt commit 9368bfe, d69667f, 0c0d2ef. Trỏ **author, ngày, danh sách file diff** ngay đầu từng commit.  
**Nói:** “Bốn task Sprint 1 ứng với ba commit code chính. #9 cho UC03–04 và #11 cho UC18, UC23 cùng hiện ở commit 9368bfe ngày 26/09: `AppUser`, `UserRole`, `TicketStatus` và mapping frontend. #13 cho UC22, UC23, UC36 nằm ở d69667f: workflow contract. #14 cho UC05, UC08 ở 0c0d2ef ngày 28/09: Technician Profile và Skill persistence. Trên GitHub, account author xác nhận commit của em; issue ID xác nhận task được giao. Em trỏ diff thay vì dựa vào tên commit.”

### 02:40–03:15 | Git của Sprint 2

**Mở:** Chrome tab A → ba hàng Sprint 2; tab C → #33, #34, #35; tab D → commit 45aee8d, ee11d14, 1d4d54d; trỏ file list `Ticket.java`, `TicketFieldValue.java`, `TicketReadService.java`, `TicketListPage.jsx`, `TicketDetailPage.jsx`.  
**Nói:** “Sprint 2 có ba task và ba commit code chính: #33/UC18, UC20 ở 45aee8d cho Ticket core; #34/UC21, UC39 ở ee11d14 cho giá trị form, lịch sử và attachment metadata; #35/UC19, UC20, UC21 ở 1d4d54d cho API cùng hai màn hình đọc Ticket. Sau đây em mở code GitHub tại từng SHA để giải thích đúng phiên bản đã đẩy lên trong Sprint 2.”

## Câu 3 - Giải thích code và luồng thực thi

### 03:15–03:55 | User và Role persistence #9, UC03–04

**Mở:** Chrome tab E → [AppUser.java tại 9368bfe](https://github.com/TuanThanh-dev19/Nexora/blob/9368bfed1282e7d1973a30b26c1a2978ff1b417d/backend/src/main/java/com/nexora/user/entity/AppUser.java), trỏ constructor, `normalizedEmail`, `@Version`; tiếp theo [UserRole.java](https://github.com/TuanThanh-dev19/Nexora/blob/9368bfed1282e7d1973a30b26c1a2978ff1b417d/backend/src/main/java/com/nexora/user/entity/UserRole.java), trỏ `@EmbeddedId`, `@MapsId`, constructor.  
**Nói:** “Với #9, `AppUser` là entity tài khoản: constructor bắt buộc email, mật khẩu hash, tên và status; `normalizedEmail` do database sinh; `@Version` phát hiện cập nhật đồng thời. `UserRole` nối user với role bằng khóa ghép. Constructor chỉ tạo assignment khi user và role đã có ID, lưu thời điểm và có thể lưu người gán. Vì vậy tham chiếu chưa tồn tại bị chặn trước khi ghi. Đây là tầng persistence cho UC03–04, không phải toàn bộ API quản trị.”

### 03:55–04:25 | Vocabulary dùng chung #11, UC18 và UC23

**Mở:** Chrome tab E → [TicketStatus.java tại 9368bfe](https://github.com/TuanThanh-dev19/Nexora/blob/9368bfed1282e7d1973a30b26c1a2978ff1b417d/backend/src/main/java/com/nexora/ticket/entity/TicketStatus.java) và [ticketStatuses.js](https://github.com/TuanThanh-dev19/Nexora/blob/9368bfed1282e7d1973a30b26c1a2978ff1b417d/frontend/src/features/tickets/constants/ticketStatuses.js); trỏ `SUBMITTED`, `ASSIGNED`, `TICKET_STATUS_LABELS`, `TICKET_STATUS_OPTIONS`.  
**Nói:** “#11 thống nhất mã trạng thái giữa SQL, Java và React. Backend dùng enum như `SUBMITTED`, `ASSIGNED`; frontend giữ đúng code đó và ánh xạ sang nhãn hiển thị. Form/filter dùng `TICKET_STATUS_OPTIONS` nên API và giao diện không tự đặt tên khác nhau. Nếu đổi mã trạng thái phải sửa đồng bộ mapping và test. Đây là vocabulary hỗ trợ UC18 và UC23, chưa phải luồng tạo hay phân công Ticket.”

### 04:25–05:05 | Workflow contract #13, UC22, UC23, UC36

**Mở:** Chrome tab E → [TicketWorkflowContract.java tại commit Sprint 1 d69667f](https://github.com/TuanThanh-dev19/Nexora/blob/d69667f18370719066b6a657dc84eadc746f9928/backend/src/main/java/com/nexora/ticket/workflow/TicketWorkflowContract.java), trỏ `requireTransition` và `buildTransitions`; giữ SHA `d69667f` trong thanh địa chỉ.  
**Nói:** “`requireTransition` nhận trạng thái hiện tại và action, lấy định nghĩa rồi chặn nếu action không được phép đi từ trạng thái đó. `buildTransitions` khai báo bảng quy tắc, ví dụ SUBMIT tạo Ticket ở SUBMITTED, BEGIN_REVIEW chuyển SUBMITTED sang UNDER_REVIEW, ASSIGN từ UNDER_REVIEW sang ASSIGNED. Contract còn ghi actor và requirement để service sử dụng. Khi đổi workflow phải sửa định nghĩa, test và các service thực thi; chỉ thêm action vào enum sẽ không đủ. Những action có trong contract không đồng nghĩa mọi API đã được viết ở checkpoint 1.”

### 05:05–05:45 | Technician persistence #14, UC05 và UC08

**Mở:** Chrome tab E → [TechnicianProfile.java tại 0c0d2ef](https://github.com/TuanThanh-dev19/Nexora/blob/0c0d2ef83feb1ff7479197b775a0c62d811df124/backend/src/main/java/com/nexora/user/entity/TechnicianProfile.java), trỏ `@MapsId`, constructor, `requirePositiveCapacity`; rồi [TechnicianSkill.java](https://github.com/TuanThanh-dev19/Nexora/blob/0c0d2ef83feb1ff7479197b775a0c62d811df124/backend/src/main/java/com/nexora/user/entity/TechnicianSkill.java), trỏ `@EmbeddedId`, `validateProficiency`.  
**Nói:** “#14 tạo profile dùng cùng ID với AppUser nhờ `@MapsId`, tránh hồ sơ kỹ thuật viên trỏ nhầm tài khoản. Constructor yêu cầu user đã lưu và sức chứa lớn hơn không; mặc định là năm Ticket đang hoạt động. `TechnicianSkill` dùng khóa ghép technician–skill và chỉ nhận mức thành thạo từ một đến năm. Sai ID hoặc capacity/proficiency thì constructor báo lỗi. Các bảng này là nền tảng cho UC05 và UC08, còn màn hình hay API cấu hình là phần khác.”

### 05:45–06:25 | Ticket core #33, UC18 và UC20

**Mở:** Chrome tab E → [Ticket.java tại 45aee8d](https://github.com/TuanThanh-dev19/Nexora/blob/45aee8d9e386dcfa490b3fc6c726e5768a4faa29/backend/src/main/java/com/nexora/ticket/entity/Ticket.java); trỏ `reporter`, `category`, `formVersion`, `status = SUBMITTED`, constructor và `requireMatchingFormVersion`, `@Version`.  
**Nói:** “#33 tạo entity Ticket làm dữ liệu gốc cho UC18 và UC20. Constructor buộc có ticketNumber, reporter, category, formVersion, location, title, description và priority. `requireMatchingFormVersion` chặn trường hợp form không thuộc category; phiếu mới khởi đầu ở `SUBMITTED`. `@Version` hỗ trợ chống ghi đè khi hai người thao tác cùng một phiếu. Model này giữ mối quan hệ và trạng thái, nhưng ở Sprint 2 task #33 chưa phải API Submit Ticket hoàn chỉnh.”

### 06:25–07:05 | Dữ liệu hỗ trợ Ticket #34, UC21 và UC39

**Mở:** Chrome tab E → [TicketFieldValue.java tại ee11d14](https://github.com/TuanThanh-dev19/Nexora/blob/ee11d141fad2bf2c52a5b6340039550f1ffce15f/backend/src/main/java/com/nexora/ticket/entity/TicketFieldValue.java), trỏ constructor và unique constraint; [TicketStatusHistory.java](https://github.com/TuanThanh-dev19/Nexora/blob/ee11d141fad2bf2c52a5b6340039550f1ffce15f/backend/src/main/java/com/nexora/ticket/entity/TicketStatusHistory.java); [TicketAttachment.java](https://github.com/TuanThanh-dev19/Nexora/blob/ee11d141fad2bf2c52a5b6340039550f1ffce15f/backend/src/main/java/com/nexora/ticket/entity/TicketAttachment.java), trỏ `storageKey`, `originalName`.  
**Nói:** “#34 bổ sung ba loại dữ liệu. `TicketFieldValue` chỉ nhận Ticket và FieldDefinition đã lưu, rồi so formVersion của field với Ticket; khác phiên bản thì báo lỗi. Unique constraint tránh trùng một field trên cùng Ticket. `TicketStatusHistory` ghi lịch sử đổi trạng thái; `TicketAttachment` lưu loại ảnh, khóa lưu trữ, tên gốc và metadata, không chứa bytes. Nhờ vậy UC21 có dữ liệu chi tiết đúng phiên bản, UC39 có metadata để hiển thị. API đọc ảnh nhị phân không nằm trong task này.”

### 07:05–08:05 | Query và phân quyền #35, UC19–21

**Mở:** Chrome tab E → [TicketListQuery.java tại 1d4d54d](https://github.com/TuanThanh-dev19/Nexora/blob/1d4d54d6694e4c5c39f57026a9f5881f72dc2e7f/backend/src/main/java/com/nexora/ticket/dto/request/TicketListQuery.java), trỏ `PARAMETERS`, `from`, sort phụ `id`; [TicketSpecifications.java](https://github.com/TuanThanh-dev19/Nexora/blob/1d4d54d6694e4c5c39f57026a9f5881f72dc2e7f/backend/src/main/java/com/nexora/ticket/repository/TicketSpecifications.java), trỏ `visibleTo`, `filters`.  
**Nói:** “Ở #35, input là GET `/api/v1/tickets` với page, size, sort, status, priority và locationId. `TicketListQuery.from` dùng allowlist: tham số lạ, lặp, số trang hoặc sort sai bị chặn trước JPA. Nó thêm `id` làm khóa sort phụ để phân trang ổn định. `visibleTo` xác định quyền: Manager/Admin có phạm vi rộng, Requester theo reporter, Technician theo assignment. `filters` tạo điều kiện status, priority, location. Service ghép hai specification bằng AND, vì filter không được mở rộng phạm vi xem. Đây là lõi của UC19 lọc và UC20 xem danh sách.”

### 08:05–08:50 | Service đọc list và detail #35

**Mở:** Chrome tab E → [TicketReadService.java tại commit Sprint 2 1d4d54d](https://github.com/TuanThanh-dev19/Nexora/blob/1d4d54d6694e4c5c39f57026a9f5881f72dc2e7f/backend/src/main/java/com/nexora/ticket/service/TicketReadService.java); trỏ `list`, `detail`, `findOne`, `mapper.detail`.  
**Nói:** “`TicketReadService.list` lấy user hiện tại, ghép quyền với filter rồi mới query SQL và phân trang; kết quả được map thành summary DTO. `detail` tìm theo cả id và phạm vi quyền; không tìm thấy hoặc không được xem đều trả unavailable. Sau đó service lấy field/option theo formVersion của Ticket, giá trị động, history và attachment metadata, rồi map detail DTO. Đây là luồng UC21: URL → controller → service → SQL → DTO. Client không nhận nguyên JPA entity hay storage key.”

### 08:50–09:25 | Hai màn hình nghiệp vụ #35

**Mở:** Chrome tab E → [TicketListPage.jsx](https://github.com/TuanThanh-dev19/Nexora/blob/1d4d54d6694e4c5c39f57026a9f5881f72dc2e7f/frontend/src/features/tickets/pages/TicketListPage.jsx), [useTicketSearchParams.js](https://github.com/TuanThanh-dev19/Nexora/blob/1d4d54d6694e4c5c39f57026a9f5881f72dc2e7f/frontend/src/features/tickets/hooks/useTicketSearchParams.js), [TicketDetailPage.jsx](https://github.com/TuanThanh-dev19/Nexora/blob/1d4d54d6694e4c5c39f57026a9f5881f72dc2e7f/frontend/src/features/tickets/pages/TicketDetailPage.jsx) tại commit Sprint 2 `1d4d54d`; trỏ `useTicketSearchParams`, `useTickets`, `useTicket(ticketId)` và `listSearch`.  
**Nói:** “Ticket List lấy filter/page từ URL và gọi `useTickets`; đổi filter reset về trang đầu. Ticket Detail dùng `useTicket(ticketId)` và giữ `listSearch` để quay lại đúng danh sách. Hai trang xử lý loading, empty, error và chỉ render dữ liệu khi query thành công. Đây là hai màn hình nghiệp vụ của #35 trong Sprint 2. Nếu thêm filter mới, phải sửa URL state, query allowlist, specification và test đồng bộ.”

### 09:25–09:45 | Kết luận

**Mở:** Excel sheet `UC Git links`, trỏ cột `Sprint`, `Issue`, `Commit`.  
**Nói:** “Tóm lại, Sprint 1 có tám UC liên quan qua bốn task, Sprint 2 có năm UC liên quan qua ba task. Mỗi phần đều truy được từ UC đến issue, commit và đoạn code em vừa giải thích.”

## Lưu ý khi quay và nộp

- Trên GitHub, **issue ID nằm ở issue**, **author/account nằm ở đầu trang commit**, **file và diff nằm bên dưới**. Các file tại commit Sprint 1–2 không có author/issue header; đừng nói rằng header đã có. Không gắn tên người vào đầu file rồi gọi đó là lịch sử Git.
- `TicketWorkflowContract.java` tại commit d69667f nằm trong `ticket/workflow`; khi quay dùng đường dẫn tại commit Sprint 1 này.
- Khi nói về filter của Sprint 2, chỉ nêu `status`, `priority`, `locationId` đúng với commit `1d4d54d`.
- Kiểm tra link video ở chế độ ẩn danh và điền vào `Thong_tin_nop_bai.txt` sau khi quay; video và link nộp do bạn tự tạo/cập nhật.
