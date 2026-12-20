# Target Microservices Architecture

## Bounded contexts and trade-offs

| Candidate | Decision | Reason from code |
| --- | --- | --- |
| Identity Service | Separate | Login, user CRUD, role/status, and JWT issuance are cohesive; user account data has its own authority. |
| Ticket Service | Separate as **Ticket Operations** | Ticket aggregate is the core business unit. Keep category/form/SLA, workforce profile/skills/service areas, and reporting close to the transaction and validation they serve. |
| Assignment Service | Merge into Ticket Operations | `TicketAssignmentService`, `TechnicianEligibilityService`, `ticket_assignments`, ticket version, status history, and active capacity count share one SQL transaction. A separate writer would require a saga/reservation protocol for a problem that is currently atomic. |
| Equipment Service | Merge with Location as **Campus Catalog** | `Asset` has a mandatory location and equipment type; eligible asset lookup is under a location URL. Asset/status/location administration belongs in one catalog database. |
| Location Service | Merge with Equipment | Location hierarchy, asset eligibility, and asset location updates are closely coupled. |
| Notification Service | Separate | Mongo notification read model and event delivery are asynchronous and do not decide ticket state. It may host the internal audit sink, avoiding a fifth business service. |
| Reporting Service | Merge into Ticket Operations | `TicketReportService` and dashboard query read ticket SQL and reuse its DTO/visibility logic. No independent reporting store or scale need is demonstrated. |

This produces four business services. If Catalog extraction fails the consistency gate, a **three-service release** (Identity, Ticket Operations including Catalog, Notification) is preferable to weakening ticket validation. That fallback preserves the four-service design as a later step.

## Technology choices

| Technology | Use and scope |
| --- | --- |
| Spring Boot 3.5.x / Java 21 | Reuse the current stack and domain code. Service-specific applications and Flyway histories replace the one backend application only during migration. |
| Spring Cloud Gateway Server MVC | One public entry at port 8080 with explicit `/api/v1` routes and header/body passthrough for multipart, CSV, attachment streams, CORS, and problem responses. MVC fits the existing blocking stack. Pin a Spring Cloud BOM compatible with Boot 3.5.x; [Spring Cloud's compatibility table](https://spring.io/projects/spring-cloud/) maps 2025.0.x to Boot 3.5.x. Verify the selected maintenance release at implementation time. |
| Spring Security/JWT | Identity issues existing Bearer contract. Each service validates signature, expiry, and role mapping; sensitive endpoints also obtain fresh ACTIVE/roles from Identity, preserving `/auth/me` semantics. Gateway authentication is defense in depth, not a substitute for service authorization. Rotate from shared HS256 to asymmetric signing only as a later security improvement if time allows. |
| REST + Spring `RestClient` | Small set of bounded, synchronous authoritative checks: Identity user/roles; Catalog location/asset snapshot; Ticket reference use. `RestClient` is a synchronous HTTP client documented by [Spring Framework](https://docs.spring.io/spring-framework/reference/integration/rest-clients.html), suitable for MVC. OpenFeign is acceptable but adds Cloud dependency and interface conventions without clear benefit at this scale. Set short timeouts, connection limits, and no automatic retries for writes. |
| Kafka + Spring Kafka | Durable delivery of committed ticket assignment/resolution events to Notification, and audit records if retained. Kafka is not on the user-facing ticket commit path. One single-node KRaft broker in Compose is sufficient for a university demo; it is not a production HA design. |
| SQL Server | Separate logical databases and credentials for Identity, Ticket Operations, and Campus Catalog; Flyway history per database. Keep all workflow writes and capacity counts in Ticket SQL. |
| MongoDB | Distinct logical databases/credentials: Ticket comments (existing dormant foundation) and Notification/audit collections. Preserve historical IDs and event keys. |
| Docker Compose | Fixed service DNS names, health checks, profiles, volumes, and environment variables. One Ticket replica while local file storage is used. No service discovery or Config Server: Compose DNS and per-service environment variables cover four services and a static topology. |

Public URLs and DTOs remain at `/api/v1`. Configure explicit gateway route families:

| Route family | Owner |
| --- | --- |
| `/api/v1/auth/**`, `/api/v1/admin/users/**` | Identity |
| `/api/v1/tickets/**`, `/api/v1/technicians/**`, `/api/v1/skills/**`, `/api/v1/categories/**`, `/api/v1/sla-policies/**`, `/api/v1/admin/categories/**`, `/api/v1/admin/form-versions/**`, `/api/v1/admin/skills/**`, `/api/v1/dashboard/**`, `/api/v1/reports/**` | Ticket Operations |
| `/api/v1/locations/**`, `/api/v1/assets/**`, `/api/v1/equipment-types/**`, `/api/v1/admin/locations/**`, `/api/v1/admin/equipment-types/**` | Campus Catalog |
| `/api/v1/notifications/**` | Notification |
| `/api/v1/public/health` | Keep the existing response through Ticket until a gateway replacement is contract-tested. |

`/locations/{id}/eligible-assets` routes to Catalog, while `/technicians/me/assigned-tickets` routes to Ticket. Explicit route tests prevent path shadowing under `/admin` and `/technicians`. Internal `/internal/v1/**` APIs are not public gateway routes.

## Security and source-of-truth rules

- Preserve numeric user IDs and role names. Keep `Authorization` and correlation headers through the gateway. For each protected action, service authorization uses both the validated JWT and a fresh Identity lookup for ACTIVE/current roles. If Identity is unavailable, fail closed for writes and sensitive reads. A cached role projection can later reduce reads, but cannot be the authorization source while immediate revocation is required.
- Use a separate short-lived service credential for internal batch user summaries and reference validation. Never infer service trust from a private URL or Docker network alone. The user Bearer token may be forwarded only for current-user validation, not for broad administrative lookup.
- Keep current HTTP status/problem shapes, paging, sorting, optimistic `version` behavior, role and relationship checks, and safe 404 semantics. Capture OpenAPI/JSON samples from current controllers as contract fixtures before extraction.
- Deny client retries for ticket POST by default. Add an optional `Idempotency-Key` at the gateway/Ticket boundary only after the existing contract is frozen; existing requests still work unchanged.

See [architecture diagram](11-mermaid-architecture-diagram.md), [communication matrix](05-inter-service-communication-matrix.md), and [risks](10-risk-assessment.md).
