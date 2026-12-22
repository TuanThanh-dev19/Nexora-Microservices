-- Serialize new events in the order in which the Ticket transaction writes them.
CREATE SEQUENCE dbo.ticket_outbox_sequence AS BIGINT START WITH 1 INCREMENT BY 1;
ALTER TABLE dbo.ticket_outbox ADD event_sequence BIGINT NULL;
GO

-- Preserve existing rows, including pending retries. V7 has no sequence for timestamp ties.
SELECT event_id, NEXT VALUE FOR dbo.ticket_outbox_sequence OVER (
    ORDER BY created_at, CASE WHEN event_type = 'TICKET_ASSIGNED' THEN 0 ELSE 1 END,
             TRY_CONVERT(BIGINT, JSON_VALUE(payload_json, '$.assignmentId')), event_id
) AS position
INTO #outbox_order
FROM dbo.ticket_outbox;

UPDATE o SET event_sequence = p.position
FROM dbo.ticket_outbox o JOIN #outbox_order p ON o.event_id = p.event_id;
DROP TABLE #outbox_order;
ALTER TABLE dbo.ticket_outbox ALTER COLUMN event_sequence BIGINT NOT NULL;
ALTER TABLE dbo.ticket_outbox ADD CONSTRAINT df_ticket_outbox_sequence
    DEFAULT (NEXT VALUE FOR dbo.ticket_outbox_sequence) FOR event_sequence;
CREATE UNIQUE INDEX ux_ticket_outbox_order ON dbo.ticket_outbox(aggregate_id, event_sequence)
    INCLUDE (status);
CREATE INDEX idx_ticket_outbox_due ON dbo.ticket_outbox(next_attempt_at, event_sequence)
    INCLUDE (aggregate_id) WHERE status <> 'PUBLISHED';
DROP INDEX idx_ticket_outbox_pending ON dbo.ticket_outbox;
