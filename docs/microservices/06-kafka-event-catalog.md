# Kafka Event Catalog

Kafka carries **post-commit facts**. It never approves a ticket transition or technician assignment. The initial runtime needs one topic, `nexora.ticket.events.v1`, keyed by `ticketId`, with `TicketAssigned` and `TicketResolved` event types. A single partition is sufficient for the demo; if partitioned later, the ticket key preserves per-ticket order. Use JSON, explicit `schemaVersion`, and consumer contract tests. Do not put JWTs, passwords, file bytes, or sensitive free-text form answers on Kafka.

## Envelope and required events

```json
{
  "eventId": "8e8f5e3b-1a29-4d64-94a8-9b29f6e73454",
  "schemaVersion": 1,
  "type": "TicketAssigned",
  "aggregateId": 812,
  "aggregateVersion": 3,
  "occurredAt": "2026-12-20T10:15:30Z",
  "correlationId": "request-id",
  "payload": {
    "ticketId": 812,
    "ticketNumber": "NX-2026-000812",
    "ticketTitle": "Projector not working",
    "assignmentId": 125,
    "technicianId": 77,
    "assignedByUserId": 12,
    "eventKey": "TICKET_ASSIGNED:812:125"
  }
}
```

The number above illustrates the `NX-{Asia/Bangkok year}-{six-digit sequence}` format in `TicketNumberGenerator`; the sequence value is only an example. `TicketAssigned` is emitted only by successful **assign**, matching the current `TicketAssignmentService` publisher. Current reassign does not publish a replacement notification, so adding one would be a separate product decision. `TicketResolved` uses the same envelope and the payload below:

```json
{
  "ticketId": 812,
  "ticketNumber": "<existing ticket number>",
  "ticketTitle": "Projector not working",
  "historyId": 291,
  "reporterId": 51,
  "resolvedByUserId": 77,
  "eventKey": "TICKET_RESOLVED:812:291"
}
```

| Type/topic | Producer | Consumer | Side effect and dedup key |
| --- | --- | --- | --- |
| `TicketAssigned` / `nexora.ticket.events.v1` | Ticket SQL outbox in assign transaction | Notification | Create `TICKET_ASSIGNED` for `technicianId`; unique existing `eventKey` on Mongo notification. |
| `TicketResolved` / same topic | Ticket SQL outbox in resolve transaction | Notification | Create `TICKET_RESOLVED` for `reporterId`; unique existing `eventKey`. |
| `AuditRecorded` / `nexora.audit.events.v1` **deferred** | Source owner outbox | Notification audit sink | Append `audit_events` with unique `eventId`; includes actor ID, action, target type/ID, before/after only after privacy review. `AuditEventRequested` listener exists, but `rg` found no publisher in current application source, so this is not part of core migrated functionality. |

The current in-process `TicketResolvedNotificationEvent` also carries outcome and resolution summary. `TicketNotificationEventListener` does not use those fields, so the proposed Kafka event omits them to reduce disclosure. The Ticket database remains their source of truth.

## Delivery protocol

Ticket writes domain rows and an `outbox_events` row in one SQL transaction. A small scheduled publisher claims pending rows with SQL Server locking, publishes to Kafka with broker acknowledgement, then marks them sent. Crash between broker ack and mark-sent may publish twice; this is expected. Notification checks `eventId` and the current unique `eventKey` before insert. Commit the Kafka offset only after Mongo persistence; use bounded exponential retry and a dead-letter topic (`nexora.ticket.events.v1.DLT`) for poison messages. Track outbox age, retry count, DLT depth, and notification lag. Replaying DLT must remain idempotent. [Spring Kafka error handling](https://docs.spring.io/spring-kafka/reference/kafka/annotation-error-handling.html) supports bounded retry and dead-letter recovery.

Keep schema changes additive under `schemaVersion=1`; incompatible changes create `v2` topic and a migration window. Validate required fields and reject unknown event `type` safely. Use one consumer group for Notification. There is no Kafka-to-SQL distributed transaction, exactly-once end-to-end claim, or saga for this flow.
