package com.nexora.ticket.service;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexora.ticket.entity.Ticket;
import com.nexora.ticket.entity.TicketAction;
import com.nexora.ticket.entity.TicketAssignment;
import com.nexora.ticket.entity.TicketStatus;
import com.nexora.ticket.entity.WorkLog;

/** Only these projections may leave the Ticket database. Never serialize the request or JPA entity. */
@Component
@Transactional(propagation = Propagation.MANDATORY)
public class TicketAuditWriter {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    public TicketAuditWriter(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public void submitted(Ticket ticket, long actor, int evidenceCount) {
        append(ticket, actor, "SUBMIT", null, Map.of("status", ticket.getStatus(), "evidenceCount", evidenceCount));
    }

    public void transition(Ticket ticket, long actor, TicketAction action, TicketStatus previous) {
        append(ticket, actor, action.name(), status(previous), status(ticket.getStatus()));
    }

    public void assigned(Ticket ticket, long actor, TicketStatus previous, TicketAssignment assignment) {
        append(ticket, actor, "ASSIGN", status(previous), assignment(assignment));
    }

    public void reassigned(Ticket ticket, long actor, TicketAssignment previous, TicketAssignment replacement) {
        append(ticket, actor, "REASSIGN", assignment(previous), assignment(replacement));
    }

    public void started(Ticket ticket, long actor, TicketStatus previous, long assignmentId) {
        append(ticket, actor, "START_WORK", status(previous),
                Map.of("status", ticket.getStatus(), "assignmentId", assignmentId));
    }

    public void workLogged(Ticket ticket, long actor, WorkLog log) {
        append(ticket, actor, "ADD_WORK_LOG", null, Map.of("workLogId", log.getId(), "logType", log.getLogType()));
    }

    public void uploaded(Ticket ticket, long actor, List<Long> attachmentIds) {
        append(ticket, actor, "UPLOAD_WORK_RESULT", null, Map.of("attachmentIds", attachmentIds));
    }

    public void resolved(Ticket ticket, long actor) {
        append(ticket, actor, "RESOLVE", status(TicketStatus.IN_PROGRESS),
                Map.of("status", ticket.getStatus(), "outcome", ticket.getResolutionOutcome()));
    }

    private static Map<String, Object> status(TicketStatus status) {
        return Map.of("status", status);
    }

    private static Map<String, Object> assignment(TicketAssignment row) {
        return Map.of("status", TicketStatus.ASSIGNED, "assignmentId", row.getId(),
                "technicianId", row.getTechnicianId());
    }

    private record Payload(String source, long actorId, String action, String targetType, long targetId,
                           Map<String, Object> before, Map<String, Object> after) {}

    private void append(Ticket ticket, long actor, String action, Map<String, Object> before, Map<String, Object> after) {
        UUID id = UUID.randomUUID();
        String body;
        try {
            body = json.writeValueAsString(new Payload("ticket-service", actor, action, "TICKET",
                    ticket.getId(), before, after));
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("Cannot serialize the Ticket audit event", failure);
        }
        jdbc.update("""
                INSERT INTO dbo.ticket_audit_outbox
                    (event_id, event_key, event_type, aggregate_id, payload_version, payload_json)
                VALUES (?, ?, 'TICKET_AUDIT', ?, 1, ?)
                """, id.toString(), "TICKET_AUDIT:" + ticket.getId() + ":" + id, ticket.getId(), body);
    }
}
