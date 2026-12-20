# Backlog và Git evidence Checkpoint 1 và 2

Phạm vi cá nhân: **Phan Tuấn Thành / TuanThanh-dev19**. Chỉ gồm **Sprint 1 (4 task)** và **Sprint 2 (3 task)** được giao trong [Product Backlog](https://docs.google.com/spreadsheets/d/15AJcAfaJRjbjWaa99LC5S-Sq339IYSZLbFSf6-FMgfQ/edit?gid=1201240531#gid=1201240531). “Done” là trạng thái của bảng tại lúc đối chiếu; ngày commit là mốc có source, không thay cho ngày nghiệm thu issue. Mã UC lấy từ bảng Use Case trong `docs/Group2_Docs_Project.docx`. Một task nền tảng chỉ hỗ trợ UC, không đồng nghĩa cá nhân hoàn thành toàn bộ UC.

## Số Use Case liên quan trong từng Sprint

| Sprint | Task cá nhân | Số UC khác nhau | UC liên quan | Commit code chính |
| --- | --- | --- | --- | --- |
| Sprint 1 | 4 task: #9, #11, #13, #14 | **8** | UC03, UC04, UC05, UC08, UC18, UC22, UC23, UC36 | [9368bfe](https://github.com/TuanThanh-dev19/Nexora/commit/9368bfed1282e7d1973a30b26c1a2978ff1b417d), [d69667f](https://github.com/TuanThanh-dev19/Nexora/commit/d69667f18370719066b6a657dc84eadc746f9928), [0c0d2ef](https://github.com/TuanThanh-dev19/Nexora/commit/0c0d2ef83feb1ff7479197b775a0c62d811df124) |
| Sprint 2 | 3 task: #33, #34, #35 | **5** | UC18, UC19, UC20, UC21, UC39 | [45aee8d](https://github.com/TuanThanh-dev19/Nexora/commit/45aee8d9e386dcfa490b3fc6c726e5768a4faa29), [ee11d14](https://github.com/TuanThanh-dev19/Nexora/commit/ee11d141fad2bf2c52a5b6340039550f1ffce15f), [1d4d54d](https://github.com/TuanThanh-dev19/Nexora/commit/1d4d54d6694e4c5c39f57026a9f5881f72dc2e7f) |

Hai Sprint có **12 UC khác nhau** vì UC18 xuất hiện ở cả hai. Đây là số UC **liên quan đến phần code được giao**, không phải 12 UC đã được cá nhân hoàn thành toàn bộ. Sprint 1 chủ yếu là entity, vocabulary và contract. Sprint 2 có luồng đọc API/UI cho UC19–21; UC18 và UC39 nhận phần persistence hỗ trợ.

| Checkpoint | Sprint / STT | Task / phạm vi | UC liên quan | Deadline | Commit đầu có code | Issue Git | File chính tại commit |
| --- | --- | --- | --- | --- | --- | --- | --- |
| CP1 | 1 / 1 | Persistence User/Role | UC03, UC04 | 25/09 | [9368bfe - 26/09](https://github.com/TuanThanh-dev19/Nexora/commit/9368bfed1282e7d1973a30b26c1a2978ff1b417d) | [#9](https://github.com/TuanThanh-dev19/Nexora/issues/9) | [AppUser.java](https://github.com/TuanThanh-dev19/Nexora/blob/9368bfed1282e7d1973a30b26c1a2978ff1b417d/backend/src/main/java/com/nexora/user/entity/AppUser.java) |
| CP1 | 1 / 3 | Canonical domain vocabulary | UC18, UC23 | 26/09 | [9368bfe - 26/09](https://github.com/TuanThanh-dev19/Nexora/commit/9368bfed1282e7d1973a30b26c1a2978ff1b417d) | [#11](https://github.com/TuanThanh-dev19/Nexora/issues/11) | [TicketStatus.java](https://github.com/TuanThanh-dev19/Nexora/blob/9368bfed1282e7d1973a30b26c1a2978ff1b417d/backend/src/main/java/com/nexora/ticket/entity/TicketStatus.java) |
| CP1 | 1 / 5 | Contract chuyển trạng thái Ticket | UC22, UC23, UC36 | 29/09 | [d69667f - 26/09](https://github.com/TuanThanh-dev19/Nexora/commit/d69667f18370719066b6a657dc84eadc746f9928) | [#13](https://github.com/TuanThanh-dev19/Nexora/issues/13) | [TicketWorkflowContract.java tại commit gốc](https://github.com/TuanThanh-dev19/Nexora/blob/d69667f18370719066b6a657dc84eadc746f9928/backend/src/main/java/com/nexora/ticket/workflow/TicketWorkflowContract.java) |
| CP1 | 1 / 6 | Persistence Technician workforce | UC05, UC08 | 29/09 | [0c0d2ef - 28/09](https://github.com/TuanThanh-dev19/Nexora/commit/0c0d2ef83feb1ff7479197b775a0c62d811df124) | [#14](https://github.com/TuanThanh-dev19/Nexora/issues/14) | [TechnicianProfile.java](https://github.com/TuanThanh-dev19/Nexora/blob/0c0d2ef83feb1ff7479197b775a0c62d811df124/backend/src/main/java/com/nexora/user/entity/TechnicianProfile.java) |
| CP2 | 2 / 19 | Persistence Ticket core | UC18, UC20 | 05/10 | [45aee8d - 03/10](https://github.com/TuanThanh-dev19/Nexora/commit/45aee8d9e386dcfa490b3fc6c726e5768a4faa29) | [#33](https://github.com/TuanThanh-dev19/Nexora/issues/33) | [Ticket.java](https://github.com/TuanThanh-dev19/Nexora/blob/45aee8d9e386dcfa490b3fc6c726e5768a4faa29/backend/src/main/java/com/nexora/ticket/entity/Ticket.java) |
| CP2 | 2 / 20 | Giá trị form, status history, attachment | UC21, UC39 | 07/10 | [ee11d14 - 05/10](https://github.com/TuanThanh-dev19/Nexora/commit/ee11d141fad2bf2c52a5b6340039550f1ffce15f) | [#34](https://github.com/TuanThanh-dev19/Nexora/issues/34) | [TicketFieldValue.java](https://github.com/TuanThanh-dev19/Nexora/blob/ee11d141fad2bf2c52a5b6340039550f1ffce15f/backend/src/main/java/com/nexora/ticket/entity/TicketFieldValue.java) |
| CP2 | 2 / 21 | API đọc list/detail và hai màn hình Ticket | UC19, UC20, UC21 | 09/10 | [1d4d54d - 07/10](https://github.com/TuanThanh-dev19/Nexora/commit/1d4d54d6694e4c5c39f57026a9f5881f72dc2e7f) | [#35](https://github.com/TuanThanh-dev19/Nexora/issues/35) | [TicketReadService.java](https://github.com/TuanThanh-dev19/Nexora/blob/1d4d54d6694e4c5c39f57026a9f5881f72dc2e7f/backend/src/main/java/com/nexora/ticket/service/TicketReadService.java) |

## Link Git theo từng UC

| UC | Tên | Issue Git và phạm vi đóng góp cá nhân |
| --- | --- | --- |
| UC03 | Manage Users | [#9](https://github.com/TuanThanh-dev19/Nexora/issues/9) - persistence User/Role; API quản trị do thành viên khác triển khai. |
| UC04 | Manage User Roles | [#9](https://github.com/TuanThanh-dev19/Nexora/issues/9) - entity/repository Role và UserRole. |
| UC05 | View Technician Profiles | [#14](https://github.com/TuanThanh-dev19/Nexora/issues/14) - persistence profile, không nhận API xem profile. |
| UC08 | Configure Technician Skills | [#14](https://github.com/TuanThanh-dev19/Nexora/issues/14) - persistence Skill/TechnicianSkill. |
| UC18 | Submit Ticket | [#11](https://github.com/TuanThanh-dev19/Nexora/issues/11) vocabulary; [#33](https://github.com/TuanThanh-dev19/Nexora/issues/33) Ticket core; không nhận create API. |
| UC19 | Filter Tickets | [#35](https://github.com/TuanThanh-dev19/Nexora/issues/35) - query/filters và UI đọc. |
| UC20 | View Tickets | [#33](https://github.com/TuanThanh-dev19/Nexora/issues/33) Ticket core; [#35](https://github.com/TuanThanh-dev19/Nexora/issues/35) list API/UI. |
| UC21 | View Ticket Details | [#34](https://github.com/TuanThanh-dev19/Nexora/issues/34) supporting persistence; [#35](https://github.com/TuanThanh-dev19/Nexora/issues/35) detail API/UI. |
| UC22 | Review Ticket | [#13](https://github.com/TuanThanh-dev19/Nexora/issues/13) - workflow contract, chưa phải endpoint review. |
| UC23 | Assign Technician | [#11](https://github.com/TuanThanh-dev19/Nexora/issues/11) vocabulary; [#13](https://github.com/TuanThanh-dev19/Nexora/issues/13) contract, chưa phải endpoint assign. |
| UC36 | Resolve Ticket | [#13](https://github.com/TuanThanh-dev19/Nexora/issues/13) - contract, chưa phải service resolve. |
| UC39 | View Ticket Attachments | [#34](https://github.com/TuanThanh-dev19/Nexora/issues/34) - attachment metadata, chưa phải API xem/tải bytes. |

## Tiến độ và giới hạn minh chứng

- CP1 có 4 task được giao. Commit code lần đầu của #9 là 26/09, sau hạn kế hoạch 25/09 một ngày; #11 đúng hạn; #13 và #14 có commit trước hạn. Đây chỉ là so sánh ngày kế hoạch với commit đầu đã xác minh.
- CP2 có 3 task được giao; các commit code đầu cho #33, #34, #35 lần lượt 03/10, 05/10, 07/10, trước hạn backlog tương ứng.
- Hai màn hình nghiệp vụ trong phạm vi #35: [TicketListPage.jsx](https://github.com/TuanThanh-dev19/Nexora/blob/1d4d54d6694e4c5c39f57026a9f5881f72dc2e7f/frontend/src/features/tickets/pages/TicketListPage.jsx) và [TicketDetailPage.jsx](https://github.com/TuanThanh-dev19/Nexora/blob/1d4d54d6694e4c5c39f57026a9f5881f72dc2e7f/frontend/src/features/tickets/pages/TicketDetailPage.jsx).
- Source của các file nêu trên không có header ghi tên tác giả/issue. Mở issue và commit thuộc Sprint 1–2 để cho thấy account/author và diff đúng mốc; không gắn tên tác giả giả vào source.
