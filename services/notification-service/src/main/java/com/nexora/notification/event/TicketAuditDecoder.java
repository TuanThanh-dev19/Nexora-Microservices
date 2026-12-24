package com.nexora.notification.event;

import java.io.IOException;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.bson.Document;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;

import static com.nexora.notification.event.InvalidTicketEvent.require;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Validate snapshots field by field. Never copy arbitrary JSON to the audit collection. */
final class TicketAuditDecoder {
    private static final Set<String> LOG_TYPES = Set.of("DIAGNOSIS", "PROGRESS", "REPAIR", "RESOLUTION", "NO_FAULT_FOUND");
    private static final Set<String> OUTCOMES = Set.of("FIXED", "TEMPORARY_FIX", "NO_FAULT_FOUND", "DUPLICATE", "UNRESOLVED");
    private final ObjectReader reader;

    TicketAuditDecoder(ObjectMapper json) {
        reader = json.readerFor(JsonNode.class).with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS,
                DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY);
    }

    Document decode(byte[] key, byte[] value) {
        require(value != null && value.length > 0 && value.length <= 65536, "INVALID_SIZE");
        try {
            JsonNode event = reader.readValue(value);
            fields(event, "eventId", "eventKey", "eventType", "aggregateId", "sequence", "payloadVersion",
                    "createdAt", "payload");
            require(id(event.get("payloadVersion")) == 1, "UNSUPPORTED_VERSION");
            String uuid = text(event, "eventId");
            require(UUID.fromString(uuid).toString().equals(uuid), "INVALID_EVENT_ID");
            long ticket = id(event.get("aggregateId"));
            require(Arrays.equals(key, Long.toString(ticket).getBytes(UTF_8)), "WRONG_PARTITION_KEY");
            require(text(event, "eventType").equals("TICKET_AUDIT")
                    && text(event, "eventKey").equals("TICKET_AUDIT:" + ticket + ":" + uuid), "KEY_MISMATCH");
            var time = OffsetDateTime.parse(text(event, "createdAt")).toInstant();
            var body = event.get("payload");
            fields(body, "source", "actorId", "action", "targetType", "targetId", "before", "after");
            require(text(body, "source").equals("ticket-service") && text(body, "targetType").equals("TICKET")
                    && id(body.get("targetId")) == ticket, "TARGET_MISMATCH");
            String action = text(body, "action");
            var audit = new Document("_id", uuid).append("source", "ticket-service")
                    .append("sequence", id(event.get("sequence"))).append("actorId", id(body.get("actorId")))
                    .append("targetType", "TICKET").append("targetId", ticket).append("action", action)
                    .append("createdAt", new Date(time.toEpochMilli()));
            snapshots(audit, action, body.get("before"), body.get("after"));
            return audit;
        } catch (IOException | IllegalArgumentException | ArithmeticException | DateTimeParseException malformed) {
            throw new InvalidTicketEvent("INVALID_AUDIT_ENVELOPE");
        }
    }

    private static void snapshots(Document audit, String action, JsonNode before, JsonNode after) {
        Document old = null;
        Document next;
        switch (action) {
            case "SUBMIT" -> {
                fields(after, "status", "evidenceCount");
                var count = after.get("evidenceCount");
                require(count.isIntegralNumber() && count.canConvertToInt()
                        && count.intValue() >= 0 && count.intValue() <= 5, "INVALID_EVIDENCE_COUNT");
                next = status(after, "SUBMITTED").append("evidenceCount", count.intValue());
            }
            case "BEGIN_REVIEW", "CLOSE" -> {
                fields(before, "status");
                fields(after, "status");
                boolean review = action.equals("BEGIN_REVIEW");
                old = status(before, review ? "SUBMITTED" : "RESOLVED");
                next = status(after, review ? "UNDER_REVIEW" : "CLOSED");
            }
            case "ASSIGN" -> {
                fields(before, "status");
                old = status(before, "UNDER_REVIEW", "REOPENED");
                next = assignment(after);
            }
            case "REASSIGN" -> {
                old = assignment(before);
                next = assignment(after);
                require(!old.get("technicianId").equals(next.get("technicianId"))
                        && !old.get("assignmentId").equals(next.get("assignmentId")), "INVALID_REASSIGNMENT");
            }
            case "START_WORK" -> {
                fields(before, "status");
                fields(after, "status", "assignmentId");
                old = status(before, "ASSIGNED");
                next = status(after, "IN_PROGRESS").append("assignmentId", id(after.get("assignmentId")));
            }
            case "ADD_WORK_LOG" -> {
                fields(after, "workLogId", "logType");
                String type = text(after, "logType");
                require(LOG_TYPES.contains(type), "INVALID_LOG_TYPE");
                next = new Document("workLogId", id(after.get("workLogId"))).append("logType", type);
            }
            case "UPLOAD_WORK_RESULT" -> {
                fields(after, "attachmentIds");
                var ids = after.get("attachmentIds");
                require(ids.isArray() && !ids.isEmpty() && ids.size() <= 5, "INVALID_ATTACHMENTS");
                List<Long> values = new ArrayList<>();
                for (JsonNode item : ids) {
                    long attachment = id(item);
                    require(!values.contains(attachment), "INVALID_ATTACHMENTS");
                    values.add(attachment);
                }
                next = new Document("attachmentIds", values);
            }
            case "RESOLVE" -> {
                fields(before, "status");
                fields(after, "status", "outcome");
                old = status(before, "IN_PROGRESS");
                String outcome = text(after, "outcome");
                require(OUTCOMES.contains(outcome), "INVALID_OUTCOME");
                next = status(after, "RESOLVED").append("outcome", outcome);
            }
            default -> throw new InvalidTicketEvent("UNKNOWN_AUDIT_ACTION");
        }
        require(old != null || before.isNull(), "UNEXPECTED_BEFORE");
        audit.append("before", old).append("after", next);
    }

    private static Document assignment(JsonNode value) {
        fields(value, "status", "assignmentId", "technicianId");
        return status(value, "ASSIGNED").append("assignmentId", id(value.get("assignmentId")))
                .append("technicianId", id(value.get("technicianId")));
    }

    private static Document status(JsonNode value, String... allowed) {
        String status = text(value, "status");
        require(Arrays.asList(allowed).contains(status), "INVALID_STATUS");
        return new Document("status", status);
    }

    private static void fields(JsonNode object, String... names) {
        require(object.isObject() && object.size() == names.length, "INVALID_FIELDS");
        for (String name : names) require(object.has(name), "INVALID_FIELDS");
    }

    private static long id(JsonNode value) {
        require(value.isIntegralNumber() && value.canConvertToLong() && value.longValue() > 0, "INVALID_ID");
        return value.longValue();
    }

    private static String text(JsonNode object, String name) {
        var value = object.path(name);
        require(value.isTextual() && !value.textValue().isBlank(), "INVALID_TEXT");
        return value.textValue();
    }
}
