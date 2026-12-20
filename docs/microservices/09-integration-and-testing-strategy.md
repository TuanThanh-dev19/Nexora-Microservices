# Integration and Testing Strategy

## Preserve the observable contract

Record current responses from the monolith before moving code: JSON fields/types, page ordering, `application/problem+json` errors, 401/403/404 distinction, `version` 409 behavior, role visibility, multipart part names and file limits, CSV headers/encoding/date zone, attachment streaming headers, notification ordering/read state, and CORS. The frontend's base URL remains `/api/v1`; Vite's `/api` proxy points to the gateway after routing is ready. Frontend route guards are not used as security tests.

| Test layer | Existing starting point | New migration-specific proof |
| --- | --- | --- |
| Unit/domain | `TicketWorkflowContractTest`, `TicketSubmissionValidatorTest`, `TechnicianEligibilityServiceTest`, `FormValidatorTest`, `TicketCsvExporterTest` | Same transition matrix, validation errors, skill/coverage/capacity calculations; DTO adapters replace JPA traversals without changing outputs. |
| MVC/API | `TicketControllerMvcTest`, auth/admin/catalog/notification/report controller tests | Golden contract comparisons through gateway, including route order and `ProblemDetail`; no `/internal/v1` public access. |
| SQL Server | Existing `*SqlServerIntegrationTest`, `TicketActionApiIntegrationTest`, `TechnicianWorkApiIntegrationTest`, `SqlServerMigrationIntegrationTest` | Per-service Flyway startup, FK/unique constraints, identity seeds, ticket number continuation, concurrent assign/reassign against real SQL Server. Test same-tech capacity under competing tickets and stale-version conflict. |
| Mongo/Kafka | `MongoPersistenceIntegrationTest`, `TicketNotificationEventListenerTest`, Notification service tests | Delivery after SQL commit, no delivery after rollback, broker outage/restart, duplicate/out-of-order replay, unique `eventKey`, DLT handling and replay, recipient privacy. |
| Frontend/black box | `frontend/src/features/**` Vitest suites, `tests/postman/ticket-regression.postman_collection.json` and runner | Full requester→manager→technician→requester flow via gateway. Ensure seeded login, dynamic form, eligible asset selector, file upload/download, my-work, dashboard/report, notification bell, and role guards still work. |
| Data migration | `infrastructure/sqlserver/verify-schema.sql` plus export/reconciliation scripts to write during implementation | Counts/checksums/IDs, active assignment uniqueness, history order, Mongo read state and attachment hashes before and after switch. |

`backend/` currently runs `mvnw.cmd verify`; `frontend/` runs `npm run lint`, `npm run test -- --maxWorkers=2`, and `npm run build`. `.github/workflows/` already runs backend and frontend jobs, with SQL Server integration opt-in via `RUN_SQLSERVER_IT=true`. Retain that baseline and add service builds plus one Compose end-to-end job after code extraction. Use real SQL Server for locking and filtered-index assertions; H2-only tests cannot prove those. Use Postman CLI/collection where available for repeatable API regression, but never treat a collection file as evidence of a passing run.

## Release gates

1. **Security:** Fresh ACTIVE/role checks, safe 404 on invisible tickets, admin-only catalog/category/user operations, current assignee work rules, notification ownership, and internal service authentication pass.
2. **Lifecycle:** Submit creates ticket/history/files once; review/assign/start/log/resolve/close and reassign preserve statuses, version increments, SLA, and assignment constraints. Operations declared only in enum/mock stay out of the core gate.
3. **Availability:** Identity/Catalog outage fails protected commands without partial ticket writes; Kafka/Mongo outage leaves committed ticket intact and outbox pending. Retries do not duplicate notifications.
4. **Data:** Every owned table/collection reconciles; no orphan external IDs, duplicate ticket number, missing upload, or unresolved Flyway version mismatch.
5. **Client:** Frontend API clients require no URL or DTO changes other than a local proxy target if needed. The seeded end-to-end flow and report CSV are usable.

Gate failure blocks the affected route switch. Keep monolith ownership for that route while fixing it; never run two write owners for one table. The Catalog consistency gate can select the documented three-service fallback without discarding completed Catalog code.
