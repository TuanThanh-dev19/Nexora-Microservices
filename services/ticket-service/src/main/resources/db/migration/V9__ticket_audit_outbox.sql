-- Audit and notification have separate leases, order and retry queues.
CREATE TABLE dbo.ticket_audit_outbox (
    event_sequence BIGINT IDENTITY(1,1) NOT NULL PRIMARY KEY,
    event_id UNIQUEIDENTIFIER NOT NULL UNIQUE,
    event_key VARCHAR(120) NOT NULL UNIQUE,
    event_type VARCHAR(80) NOT NULL CHECK (event_type = 'TICKET_AUDIT'),
    aggregate_id BIGINT NOT NULL CHECK (aggregate_id > 0),
    payload_version INT NOT NULL CHECK (payload_version = 1),
    payload_json NVARCHAR(MAX) NOT NULL CHECK (ISJSON(payload_json, OBJECT) = 1),
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING'
        CHECK (status IN ('PENDING', 'PUBLISHING', 'PUBLISHED', 'FAILED')),
    attempts INT NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    created_at DATETIMEOFFSET(7) NOT NULL DEFAULT SYSUTCDATETIME(),
    next_attempt_at DATETIMEOFFSET(7) NOT NULL DEFAULT SYSUTCDATETIME(),
    published_at DATETIMEOFFSET(7) NULL,
    last_error NVARCHAR(1000) NULL,
    CONSTRAINT ck_ticket_audit_published CHECK (status <> 'PUBLISHED' OR published_at IS NOT NULL)
);
CREATE INDEX idx_ticket_audit_order ON dbo.ticket_audit_outbox(aggregate_id, event_sequence)
    INCLUDE (status);
CREATE INDEX idx_ticket_audit_due ON dbo.ticket_audit_outbox(next_attempt_at, event_sequence)
    INCLUDE (aggregate_id) WHERE status <> 'PUBLISHED';
