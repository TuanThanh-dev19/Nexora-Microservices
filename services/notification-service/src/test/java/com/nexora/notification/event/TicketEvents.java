package com.nexora.notification.event;

import java.util.UUID;

import static java.nio.charset.StandardCharsets.UTF_8;

final class TicketEvents {
    static final byte[] KEY = "7".getBytes(UTF_8);
    static final String ID = UUID.randomUUID().toString();
    static final String ASSIGNED = """
            {"eventId":"%s","eventKey":"TICKET_ASSIGNED:7:31","eventType":"TICKET_ASSIGNED",
             "aggregateId":7,"sequence":10,"payloadVersion":1,"createdAt":"2026-10-10T09:00:00+07:00",
             "payload":{"ticketId":7,"ticketNumber":"T-7","ticketTitle":"Sửa đèn",
                        "assignmentId":31,"technicianId":5,"assignedByUserId":2}}
            """.formatted(ID);
    static final String RESOLVED = """
            {"eventId":"%s","eventKey":"TICKET_RESOLVED:7:99","eventType":"TICKET_RESOLVED",
             "aggregateId":7,"sequence":12,"payloadVersion":1,"createdAt":"2026-10-10T03:00:00Z",
             "payload":{"ticketId":7,"ticketNumber":"T-7","ticketTitle":"Sửa đèn",
                        "historyId":99,"reporterId":8,"resolvedByUserId":5,"outcome":"FIXED",
                        "resolutionSummary":"private details"}}
            """.formatted(UUID.randomUUID());

    private TicketEvents() {}
}
