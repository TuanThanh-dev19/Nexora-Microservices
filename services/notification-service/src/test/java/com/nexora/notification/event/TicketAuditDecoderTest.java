package com.nexora.notification.event;

import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import com.fasterxml.jackson.databind.ObjectMapper;

import static com.nexora.notification.event.TicketEvents.KEY;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TicketAuditDecoderTest {
    private final TicketAuditDecoder decoder = new TicketAuditDecoder(new ObjectMapper());
    private static final String ASSIGNED = "{\"status\":\"ASSIGNED\",\"assignmentId\":31,\"technicianId\":5}";
    private static final String STARTED = "{\"status\":\"IN_PROGRESS\"}";

    static String audit(String action, String before, String after) {
        return """
                {"eventId":"%1$s","eventKey":"TICKET_AUDIT:7:%1$s","eventType":"TICKET_AUDIT",
                 "aggregateId":7,"sequence":10,"payloadVersion":1,"createdAt":"2026-10-10T09:00:00+07:00",
                 "payload":{"source":"ticket-service","actorId":3,"action":"%2$s","targetType":"TICKET",
                 "targetId":7,"before":%3$s,"after":%4$s}}
                """.formatted(UUID.randomUUID(), action, before, after);
    }

    static Stream<String> valid() {
        return Stream.of(
                audit("SUBMIT", null, "{\"status\":\"SUBMITTED\",\"evidenceCount\":1}"),
                audit("BEGIN_REVIEW", "{\"status\":\"SUBMITTED\"}", "{\"status\":\"UNDER_REVIEW\"}"),
                audit("ASSIGN", "{\"status\":\"UNDER_REVIEW\"}", ASSIGNED),
                audit("REASSIGN", ASSIGNED, "{\"status\":\"ASSIGNED\",\"assignmentId\":32,\"technicianId\":6}"),
                audit("START_WORK", "{\"status\":\"ASSIGNED\"}", "{\"status\":\"IN_PROGRESS\",\"assignmentId\":31}"),
                audit("ADD_WORK_LOG", null, "{\"logType\":\"PROGRESS\",\"workLogId\":9007199254740993}"),
                audit("UPLOAD_WORK_RESULT", null, "{\"attachmentIds\":[9,11]}"),
                audit("RESOLVE", STARTED, "{\"status\":\"RESOLVED\",\"outcome\":\"FIXED\"}"),
                audit("CLOSE", "{\"status\":\"RESOLVED\"}", "{\"status\":\"CLOSED\"}"));
    }

    @ParameterizedTest(name = "valid audit projection {index}")
    @MethodSource("valid")
    void acceptsOnlyTheExpectedAuditProjection(String raw) {
        var item = decoder.decode(KEY, raw.getBytes(UTF_8));
        assertThat(item.getLong("targetId")).isEqualTo(7);
        assertThat(item.getLong("actorId")).isEqualTo(3);
        assertThat(item.getDate("createdAt").toInstant()).hasToString("2026-10-10T02:00:00Z");
        assertThat(item).containsOnlyKeys("_id", "source", "sequence", "actorId", "targetType", "targetId",
                "action", "createdAt", "before", "after");
    }

    static Stream<String> invalid() {
        String submit = valid().findFirst().orElseThrow();
        return Stream.of("null", "{}", "[]", "{", submit + submit,
                submit.replace("ticket-service", "other"),
                submit.replace("SUBMIT\"", "UPDATE\""),
                submit.replace("TICKET_AUDIT:7", "TICKET_AUDIT:8"),
                submit.replace("\"targetId\":7", "\"targetId\":8"),
                submit.replace("\"actorId\":3", "\"actorId\":null"),
                submit.replace("\"actorId\":3", "\"actorId\":2,\"actorId\":3"),
                submit.replace("\"payloadVersion\":1", "\"payloadVersion\":2"),
                submit.replace("\"before\":null", "\"before\":{\"password\":\"private\"}"),
                submit.replace("\"after\":", "\"token\":\"private\",\"after\":"),
                submit.replace("\"evidenceCount\":1", "\"evidenceCount\":6"),
                audit("ASSIGN", STARTED, ASSIGNED), audit("REASSIGN", ASSIGNED, ASSIGNED),
                audit("CLOSE", null, null), audit("RESOLVE", STARTED, "{\"status\":\"RESOLVED\",\"outcome\":\"X\"}"),
                audit("ADD_WORK_LOG", null, "{\"logType\":\"REPAIR\",\"workLogId\":0}"),
                audit("UPLOAD_WORK_RESULT", null, "{\"attachmentIds\":[1,1]}"),
                audit("UPLOAD_WORK_RESULT", null, "{\"attachmentIds\":[1],\"storageKey\":\"private\"}"));
    }

    @ParameterizedTest(name = "reject invalid audit {index}")
    @MethodSource("invalid")
    void rejectsMalformedOrSensitivePayloads(String raw) {
        assertThatThrownBy(() -> decoder.decode(KEY, raw.getBytes(UTF_8))).isInstanceOf(InvalidTicketEvent.class)
                .hasNoCause().hasMessageMatching("[A-Z_]+");
    }
}
