package com.nexora.ticket.service;

import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexora.ticket.entity.Ticket;
import com.nexora.ticket.entity.TicketAssignment;

@Component
public class TicketOutboxWriter {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    public TicketOutboxWriter(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public void assigned(Ticket ticket, TicketAssignment assignment, Long actorId) {
        write("TICKET_ASSIGNED:" + ticket.getId() + ":" + assignment.getId(),
                "TICKET_ASSIGNED", ticket.getId(),
                new AssignedPayload(ticket.getId(), ticket.getTicketNumber(), ticket.getTitle(),
                        assignment.getId(), assignment.getTechnicianId(), actorId));
    }

    public void resolved(Ticket ticket, Long historyId, Long actorId) {
        write("TICKET_RESOLVED:" + ticket.getId() + ":" + historyId,
                "TICKET_RESOLVED", ticket.getId(),
                new ResolvedPayload(ticket.getId(), ticket.getTicketNumber(), ticket.getTitle(),
                        historyId, ticket.getReporterId(), actorId, ticket.getResolutionOutcome().name(),
                        ticket.getResolutionSummary()));
    }

    private void write(String eventKey, String eventType, Long ticketId, Object payload) {
        String data;
        try {
            data = json.writeValueAsString(payload);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Could not serialize Ticket event.", exception);
        }
        jdbc.update("""
                INSERT INTO dbo.ticket_outbox
                    (event_id, event_key, event_type, aggregate_id, payload_version, payload_json)
                VALUES (?, ?, ?, ?, 1, ?)
                """, UUID.randomUUID().toString(), eventKey, eventType, ticketId, data);
    }

    public record AssignedPayload(Long ticketId, String ticketNumber, String ticketTitle,
            Long assignmentId, Long technicianId, Long assignedByUserId) {}
    public record ResolvedPayload(Long ticketId, String ticketNumber, String ticketTitle,
            Long historyId, Long reporterId, Long resolvedByUserId,
            String outcome, String resolutionSummary) {}
}
