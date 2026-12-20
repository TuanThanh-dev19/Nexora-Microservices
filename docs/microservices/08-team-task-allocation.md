# Team Task Allocation

Proposed mapping uses the five names documented in `docs/TEAM_CONTRIBUTIONS_ANALYSIS.md` as a **suggested allocation**, not a claim of availability or final ownership. Work is split by files and contracts to reduce merge conflicts. The leader owns integration decisions and the hardest workflow invariant; each other developer owns one bounded area with tests. Pair reviews happen across boundaries.

| Developer | Primary ownership | Shared/integration responsibility | Main files later |
| --- | --- | --- | --- |
| **Phan Tuấn Thành (leader)** | Architecture freeze, Ticket workflow/assignment/outbox, cutover decision and merge order | Cross-service contract review, security/consistency gate, DB reconciliation and final demo | `ticket/service/TicketAssignmentService.java`, `TechnicianEligibilityService.java`, `TicketWorkflowContract.java`, `ticket/repository/*` |
| **Trần Phan Nhật Huy** | Identity service, user/role/status migration, gateway/Compose routing baseline | Current-user and profile-provisioning contracts; auth regression and Postman | `auth/*`, `user/controller/AdminUserController.java`, `user/service/AdminUserService.java`, identity Flyway, future gateway/Compose |
| **Tô Phi Oanh** | Campus Catalog service: assets, locations, equipment types | Catalog validation/reference-use API, asset/location concurrency tests | `asset/*`, `location/*`, catalog Flyway |
| **Lâm Thoại Thanh** | Ticket categories/forms, SLA references, submission validation/multipart create | Contract fixtures for submit and published-form; integrate with leader's Ticket module through narrow ports | `category/*`, `sla/*`, `ticket/service/TicketCreateService.java`, `TicketSubmissionValidator.java` |
| **Trần Quốc Thái** | Notification service, Ticket reporting/dashboard and frontend/gateway contract QA | Mongo/Kafka replay testing, report CSV, shared API error/pagination and CI integration | `notification/*`, `audit/*`, `report/*`, `dashboard/*`, `tests/postman/*`, frontend tests |

**Merge discipline.** Each owner edits its listed area on a separate `codex/` or team branch. Shared DTO/security/error contracts are reviewed in week 1 and changed by one designated owner at a time. Thành integrates Ticket submission and workflow; Thái integrates Notification consumer and reporting; Huy reviews fresh-role behavior; Oanh and Thoại Thanh jointly review Catalog checks used by submit. Huy is the single editor of `compose.yaml` and gateway route files until integration; Thái owns CI and frontend proxy changes; leader reviews and merges them. Use draft PRs until integration gates pass.

## Proposed GitHub issue backlog

These are **issue specifications to create after approval**, not claims that GitHub issues already exist. NEX-XXX IDs are project planning identifiers; actual GitHub issue numbers may differ.

| ID | Owner | Week | Deliverable / dependency | Done when |
| --- | --- | --- | --- | --- |
| NEX-001 | Thành | 1 | Baseline, ADR, source/schema inventory | Contracts and data counts signed off. |
| NEX-002 | Thái | 1 | Golden API/CSV/multipart fixtures | Existing monolith tests and Postman baseline recorded. |
| NEX-003 | Huy | 1–2 | Gateway routes and Compose skeleton; NEX-001 | All paths proxy with unchanged contract. |
| NEX-004 | Huy | 2 | Identity SQL, login/me/admin user; NEX-001 | Auth/revocation/ID migration tests pass. |
| NEX-005 | Huy + Thành | 2–3 | Current-user, batch summary, profile ensure contracts; NEX-004 | No stale-role authorization and profile provisioning reconciles. |
| NEX-006 | Oanh | 2–3 | Catalog location/equipment/asset service; NEX-001 | CRUD/eligibility contract tests pass. |
| NEX-007 | Oanh + Thoại Thanh | 3–4 | Catalog ticket validation and reference-use; NEX-006, NEX-009 | Race policy demonstrated or fallback chosen. |
| NEX-008 | Thoại Thanh | 2–3 | Ticket category/form/SLA migration; NEX-001 | Publish and stored-form tests pass. |
| NEX-009 | Thoại Thanh | 3 | Ticket submit/multipart/validation; NEX-008 | Current submit tests pass through gateway. |
| NEX-010 | Thành | 3–4 | Ticket lifecycle/assignment/work logs/capacity; NEX-005 | Concurrent assignment and lifecycle tests pass. |
| NEX-011 | Thái | 3–4 | Dashboard/report/CSV in Ticket; NEX-010 read model | Role counts and CSV contract pass. |
| NEX-012 | Thái | 2–4 | Notification Mongo/API/Kafka consumer; NEX-001 | Recipient scope and replay dedup pass. |
| NEX-013 | Thành | 4 | Ticket SQL outbox and Kafka publisher; NEX-010 | Event survives crash and retry. |
| NEX-014 | Thành + Thái | 5 | Data migration/reconciliation and gateway switch; NEX-003–013 | Counts/checksums/IDs and rollback drill pass. |
| NEX-015 | All, leader signs off | 5 | End-to-end integration, CI, demo; NEX-014 | Phase 5 acceptance matrix is green or documented exception approved. |

Weekly order: W1 contract baseline and gateway; W2 Identity, Catalog, category/form, Notification in parallel; W3 Ticket submit/workflow and owner databases; W4 Catalog cut decision and Kafka/outbox integration; W5 reconciliation, regression, and cutover rehearsal. Protect the leader from becoming the sole merge bottleneck by requiring owners to deliver contract tests with each PR.
