package com.nexora.ticket.outbox;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class TicketOutboxStore {
    record Claim(UUID id, String key, String type, long ticketId, long sequence, int payloadVersion,
                 String payload, OffsetDateTime createdAt, int attempt) {}

    private final JdbcTemplate jdbc;

    TicketOutboxStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // A single statement owns a short SQL transaction. Never skip a locked predecessor
    // in the subquery: a later event must not overtake a retry for the same ticket.
    Optional<Claim> claim() {
        return jdbc.query("""
                WITH candidate AS (
                    SELECT TOP (1) o.*
                    FROM dbo.ticket_outbox o WITH (UPDLOCK, READPAST, READCOMMITTEDLOCK)
                    WHERE o.status <> 'PUBLISHED' AND o.next_attempt_at <= SYSUTCDATETIME()
                      AND NOT EXISTS (
                          SELECT 1 FROM dbo.ticket_outbox earlier
                          WHERE earlier.aggregate_id = o.aggregate_id
                            AND earlier.event_sequence < o.event_sequence
                            AND earlier.status <> 'PUBLISHED'
                      )
                    ORDER BY o.next_attempt_at, o.event_sequence
                )
                UPDATE candidate SET status = 'PUBLISHING', attempts = attempts + 1,
                    next_attempt_at = DATEADD(second, 60, SYSUTCDATETIME())
                OUTPUT inserted.event_id, inserted.event_key, inserted.event_type, inserted.aggregate_id,
                    inserted.event_sequence, inserted.payload_version, inserted.payload_json,
                    inserted.created_at, inserted.attempts
                """, (rs, row) -> new Claim(UUID.fromString(rs.getString("event_id")),
                rs.getString("event_key"), rs.getString("event_type"), rs.getLong("aggregate_id"),
                rs.getLong("event_sequence"), rs.getInt("payload_version"), rs.getString("payload_json"),
                rs.getObject("created_at", OffsetDateTime.class), rs.getInt("attempts"))).stream().findFirst();
    }

    // The attempt number fences off late completions after another worker recovers an expired claim.
    boolean published(Claim claim) {
        return jdbc.update("""
                UPDATE dbo.ticket_outbox SET status = 'PUBLISHED', published_at = SYSUTCDATETIME(), last_error = NULL
                WHERE event_id = ? AND status = 'PUBLISHING' AND attempts = ?
                """, claim.id().toString(), claim.attempt()) == 1;
    }

    boolean failed(Claim claim, String reason) {
        int delay = Math.min(300, 1 << Math.min(9, claim.attempt() - 1));
        return jdbc.update("""
                UPDATE dbo.ticket_outbox SET status = 'FAILED', last_error = ?,
                    next_attempt_at = DATEADD(second, ?, SYSUTCDATETIME())
                WHERE event_id = ? AND status = 'PUBLISHING' AND attempts = ?
                """, reason, delay, claim.id().toString(), claim.attempt()) == 1;
    }

    long backlog() {
        return jdbc.queryForObject("SELECT COUNT_BIG(*) FROM dbo.ticket_outbox WHERE status <> 'PUBLISHED'", Long.class);
    }
}
