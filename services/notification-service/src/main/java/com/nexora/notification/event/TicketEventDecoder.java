package com.nexora.notification.event;

import java.io.IOException;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.Set;
import java.util.UUID;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import com.nexora.notification.document.NotificationDocument;
import com.nexora.notification.domain.NotificationType;

import static com.nexora.notification.event.InvalidTicketEvent.require;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Local, versioned wire contract. No Ticket entities or Java type headers cross the broker. */
final class TicketEventDecoder {
    private static final Set<String> OUTCOMES = Set.of(
            "FIXED", "TEMPORARY_FIX", "NO_FAULT_FOUND", "DUPLICATE", "UNRESOLVED");
    private final ObjectReader reader;

    TicketEventDecoder(ObjectMapper json) {
        reader = json.readerFor(JsonNode.class).with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS,
                DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY);
    }

    NotificationDocument decode(byte[] key, byte[] value) {
        require(value != null && value.length > 0 && value.length <= 65536, "INVALID_SIZE");
        try {
            JsonNode event = reader.readValue(value);
            require(id(event, "payloadVersion") == 1, "UNSUPPORTED_VERSION");
            String eventId = text(event, "eventId", 36);
            require(UUID.fromString(eventId).toString().equals(eventId), "INVALID_EVENT_ID");
            long ticketId = id(event, "aggregateId");
            id(event, "sequence");
            require(Arrays.equals(key, Long.toString(ticketId).getBytes(UTF_8)), "WRONG_PARTITION_KEY");
            var createdAt = OffsetDateTime.parse(text(event, "createdAt", 48)).toInstant();
            createdAt.toEpochMilli(); // Ensure the timestamp fits a BSON date.
            JsonNode payload = event.path("payload");
            require(id(payload, "ticketId") == ticketId, "TICKET_MISMATCH");
            String number = text(payload, "ticketNumber", 30);
            String title = text(payload, "ticketTitle", 200);
            String eventKey = text(event, "eventKey", 100);
            var type = NotificationType.valueOf(text(event, "eventType", 32));
            return switch (type) {
                case TICKET_ASSIGNED -> {
                    require(eventKey.equals(type + ":" + ticketId + ":" + id(payload, "assignmentId")),
                            "KEY_MISMATCH");
                    id(payload, "assignedByUserId");
                    yield NotificationDocument.fromEvent(eventId, eventKey, id(payload, "technicianId"),
                            ticketId, type, "Phân công phiếu " + number,
                            "Bạn đã được phân công xử lý phiếu #" + number + ": " + title, createdAt);
                }
                case TICKET_RESOLVED -> {
                    require(eventKey.equals(type + ":" + ticketId + ":" + id(payload, "historyId")),
                            "KEY_MISMATCH");
                    id(payload, "resolvedByUserId");
                    require(OUTCOMES.contains(text(payload, "outcome", 32)), "INVALID_OUTCOME");
                    text(payload, "resolutionSummary", 1000);
                    yield NotificationDocument.fromEvent(eventId, eventKey, id(payload, "reporterId"),
                            ticketId, type, "Phiếu " + number + " đã được giải quyết",
                            "Phiếu #" + number + " (" + title + ") đã được giải quyết.", createdAt);
                }
            };
        } catch (IOException | DateTimeParseException | IllegalArgumentException | ArithmeticException malformed) {
            // Jackson exceptions may contain original private payloads.
            throw new InvalidTicketEvent("INVALID_ENVELOPE");
        }
    }

    private static long id(JsonNode object, String field) {
        JsonNode node = object.path(field);
        require(node.isIntegralNumber() && node.canConvertToLong() && node.longValue() > 0, "INVALID_ID");
        return node.longValue();
    }

    private static String text(JsonNode object, String field, int max) {
        String value = object.path(field).textValue();
        require(value != null && !value.isBlank() && value.length() <= max, "INVALID_TEXT");
        return value;
    }
}
