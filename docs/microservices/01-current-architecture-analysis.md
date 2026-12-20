# Current Architecture Analysis

## Running system

`backend/` is one Java 21, Spring Boot 3.5.16 MVC application (`backend/pom.xml`). It uses Spring Security resource server, JPA/Flyway, SQL Server, Spring Data MongoDB, local file storage, and springdoc. `frontend/` is a React 19/Vite SPA with Axios, TanStack Query, route guards, feature API clients, and `/api/v1` as the default base URL. `frontend/vite.config.js` proxies `/api` to `localhost:8080`. `compose.yaml` runs SQL Server 2022, one database initialization container, and MongoDB 8; the backend and frontend run separately per `README.md`. There is no gateway, Kafka broker, discovery server, or service-specific database today. `.env.example` uses one SQL database and one Mongo database.

The backend is a modular monolith: `auth`, `user`, `ticket`, `category`, `sla`, `asset`, `location`, `notification`, `audit`, `dashboard`, and `report` are packages inside one process, not independent services. Its runtime SQL schema has identity, location/asset, category/form, ticket/workflow, technician/skill, and SLA tables. Mongo collections are `ticket_comments`, `notifications`, and `audit_events` (`TicketCommentDocument`, `NotificationDocument`, `AuditEvent`). Flyway V8 drops the old SQL comment, notification, and audit tables after a verified V7-era backfill; they are **not current SQL owners**. `ticket_feedback`, `ticket_accuracy_reviews`, `violation_cases`, and `violation_appeals` exist in SQL but have no corresponding implemented controller/service in this checkout.

## Authentication, authorization, and client contract

`SecurityConfig` allows login, public health, Swagger, and actuator health without a token and requires authentication elsewhere. `AuthService` checks BCrypt and ACTIVE status, signs an HS256 JWT with `sub=userId`, `roles`, `iat`, and `exp` (8 hours), and rereads user/roles/status for `/auth/me`. Controllers and services use method/role and relationship checks. `TicketSpecifications.visibleTo` grants manager/admin all tickets, requester their own, and technician any ticket with a current **or historical** assignment. Invisible detail returns the same 404 as missing. `NotificationController` scopes list/read operations to the current recipient. Current frontend stores the token in `sessionStorage`, attaches Bearer to requests, and clears local session on 401 (`frontend/src/shared/api/httpClient.js`).

The frontend relies on stable URLs, page envelopes, status values, `version` conflicts, problem JSON, multipart uploads, and private attachment content. Route guards in `frontend/src/app/router.jsx` are user experience only; backend authorization remains authoritative. `frontend/src/features/tickets/api/ticketApi.js` includes calls for reopen, reject, cancel, unassign, comments, and feedback, but their existence does not make those endpoints live. `README.md` and `frontend/src/shared/config/demoScope.js` mark several as disabled or mock-only. The implemented workflow endpoints are listed in the service matrix.

## Business and transaction boundaries

| Current operation | Single-process dependencies and invariant |
| --- | --- |
| Submit ticket | `TicketCreateService` rereads ACTIVE requester; pessimistically locks category, published form, location, optional asset, configured skill/SLA; validates dynamic answers and up to five images; generates SQL sequence number; inserts ticket, values, attachment metadata, and initial history in one SQL transaction. File bytes are written to local disk with rollback cleanup. |
| Assign/reassign | `TicketAssignmentService` locks ticket then technician profile; `TechnicianEligibilityService` checks active role/status, availability, capacity from active assignments, required skill, and ancestor service-area coverage. Ticket status/version, assignment row, and history commit together. Reassign ends old assignment before inserting the new one; a filtered unique index enforces one active assignment. |
| Start/log/resolve/close | Current assignee and version/state checks guard work; resolve requires a saved work log, ends assignment, writes history, and publishes an in-process event. Reporter closes resolved ticket. `TicketWorkflowContract` defines additional actions, but only the implemented controller paths are operational. |
| Asset and technician administration | Asset status plus history are atomic in `AssetService`. Technician skills/service areas/profile are written in SQL; `AdminUserService` creates technician profiles when a TECHNICIAN role is added and locks a profile before changing roles/status to serialize against assignment. |
| Read/report | `TicketResponseMapper` dereferences user/category/location/asset JPA objects. `TicketReportService` and `TicketDashboardSummaryQuery` query ticket SQL directly. Dashboard visibility reuses ticket specifications; reporting is a manager/admin endpoint. |
| Notification/audit | `TicketNotificationEventListener` handles assigned/resolved in-process events after SQL commit and writes Mongo. Notification has `eventKey` dedup and three in-process retries. `AfterCommitAuditEventListener` exists, but no `AuditEventRequested` publisher was found in application source. A process crash or exhausted retry can lose notification delivery; no durable outbox exists. |

## Coupling and migration challenges

1. Cross-package JPA relationships and SQL FKs span `tickets → app_users/locations/assets`, `assets → locations`, technician service areas → locations, and form creator/publisher → users. `TicketResponseMapper`, report queries, and eligibility depend on joins and live entities.
2. Exact validation at submit depends on locks over category, location, asset, skill, and SLA; a REST check cannot hold those remote locks through a Ticket commit. Asset relocation/deactivation and location edits need explicit behavior after extraction.
3. Identity status/role changes and profile capacity checks currently share a database lock order. Moving users alone requires fresh identity checks and a documented race policy.
4. Existing local attachment bytes are addressed by storage keys and served through authorized Ticket endpoints. Multiple Ticket replicas need a shared durable volume or object storage; the five-week plan uses one Ticket replica and a mounted persistent volume.
5. Mongo legacy backfill and V8 ordering must be respected. Do not replay V1–V15 unchanged into each service database because cross-domain FKs and table drops assume the monolith schema.
6. The working tree contains edits and untracked migration files, including V13–V15. Freeze a reviewed baseline before implementation; do not overwrite or silently exclude those files from schema design.

## Current access rules to keep

| Surface | Current backend rule |
| --- | --- |
| Login/public health | Public; all other `/api/v1` paths require an authenticated JWT under `SecurityConfig`. |
| User, category, location, equipment administration | ADMIN via controller checks; technician configuration and asset administration allow MANAGER/ADMIN. |
| Ticket read/dashboard | Ticket list/detail and dashboard use current role/relationship visibility; manager/admin all, requester own, technician any historically assigned ticket. |
| Ticket commands | Submit requires active REQUESTER; review/assign/reassign MANAGER/ADMIN; start/work log/result upload/resolve require active current TECHNICIAN assignee; close requires the reporter with REQUESTER role. |
| Reports | MANAGER/ADMIN. |
| Notifications | Current authenticated recipient only; foreign notification IDs return safe 404. |

Evidence: `backend/src/main/java/com/nexora/{config/SecurityConfig.java,auth/service/AuthService.java,ticket/service/TicketCreateService.java,ticket/service/TicketAssignmentService.java,ticket/service/TechnicianEligibilityService.java,ticket/repository/TicketSpecifications.java,ticket/service/TicketResponseMapper.java,notification/listener/TicketNotificationEventListener.java,audit/event/AfterCommitAuditEventListener.java}`, `backend/src/main/resources/db/migration/`, `compose.yaml`, and the frontend API clients.
