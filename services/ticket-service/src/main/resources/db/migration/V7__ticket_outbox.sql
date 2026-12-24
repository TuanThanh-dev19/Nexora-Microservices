CREATE TABLE dbo.ticket_outbox (
    event_id UNIQUEIDENTIFIER NOT NULL,
    event_key VARCHAR(120) NOT NULL,
    event_type VARCHAR(80) NOT NULL,
    aggregate_id BIGINT NOT NULL,
    payload_version INT NOT NULL,
    payload_json NVARCHAR(MAX) NOT NULL,
    status VARCHAR(20) NOT NULL CONSTRAINT df_ticket_outbox_status DEFAULT 'PENDING',
    attempts INT NOT NULL CONSTRAINT df_ticket_outbox_attempts DEFAULT 0,
    created_at DATETIMEOFFSET(7) NOT NULL CONSTRAINT df_ticket_outbox_created_at DEFAULT SYSUTCDATETIME(),
    next_attempt_at DATETIMEOFFSET(7) NOT NULL CONSTRAINT df_ticket_outbox_next_attempt DEFAULT SYSUTCDATETIME(),
    published_at DATETIMEOFFSET(7) NULL,
    last_error NVARCHAR(1000) NULL,
    CONSTRAINT pk_ticket_outbox PRIMARY KEY (event_id),
    CONSTRAINT uq_ticket_outbox_event_key UNIQUE (event_key),
    CONSTRAINT ck_ticket_outbox_payload CHECK (ISJSON(payload_json, OBJECT) = 1),
    CONSTRAINT ck_ticket_outbox_status CHECK (status IN ('PENDING', 'PUBLISHING', 'PUBLISHED', 'FAILED')),
    CONSTRAINT ck_ticket_outbox_attempts CHECK (attempts >= 0),
    CONSTRAINT ck_ticket_outbox_published CHECK (status <> 'PUBLISHED' OR published_at IS NOT NULL)
);
CREATE INDEX idx_ticket_outbox_pending ON dbo.ticket_outbox (next_attempt_at, created_at)
    WHERE status IN ('PENDING', 'FAILED');
