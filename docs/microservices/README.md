# Nexora microservices migration plan

Planning baseline: current working tree, 20 December 2026. This is a design proposal, not an implementation record. No application code, schema, or Compose configuration was changed for this plan. The working tree already contained unrelated edits when analysis began.

## Decision in one page

Use **four deployable business services plus one gateway**: Identity; Ticket Operations (tickets, assignment, technician configuration, categories/forms, SLA, reporting); Campus Catalog (locations, equipment types, assets); and Notification (in-app delivery and audit sink). Keep ticket status, assignment, work logs, and capacity in one SQL Server database so their existing transaction can survive. Use REST for authoritative validation and Kafka only for post-commit notification/audit delivery. Keep `/api/v1` and response shapes at the gateway. Deploy services behind static Docker Compose names; no registry or Config Server.

The hardest cut is Ticket versus Campus Catalog: today's submit and assignment paths lock location and asset rows in the same SQL transaction. The proposed split requires versioned catalog checks and a controlled cutover. If strict cross-domain atomicity is a release requirement, keep Catalog in Ticket Operations for the five-week delivery and extract it later. This is an explicit gate, not a hidden loss of consistency.

## Documents

1. [Current Architecture Analysis](01-current-architecture-analysis.md)
2. [Target Microservices Architecture](02-target-microservices-architecture.md)
3. [Service Responsibility Matrix](03-service-responsibility-matrix.md)
4. [Database Ownership Matrix](04-database-ownership-matrix.md)
5. [Inter-service Communication Matrix](05-inter-service-communication-matrix.md)
6. [Kafka Event Catalog](06-kafka-event-catalog.md)
7. [Migration Roadmap](07-migration-roadmap.md)
8. [Team Task Allocation](08-team-task-allocation.md)
9. [Integration and Testing Strategy](09-integration-and-testing-strategy.md)
10. [Risk Assessment](10-risk-assessment.md)
11. [Mermaid Architecture Diagram](11-mermaid-architecture-diagram.md)

Source of truth for current behavior is the code and Flyway migrations in `backend/`, API clients in `frontend/src/features/`, and `compose.yaml`. The architectural links to external framework documentation justify technology compatibility, not claims about the repository.
