package com.nexora.notification.event;

import java.time.Instant;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexora.notification.domain.NotificationType;

import static com.nexora.notification.event.TicketEvents.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TicketEventDecoderTest {
    private final TicketEventDecoder decoder = new TicketEventDecoder(new ObjectMapper());

    @Test
    void assignmentUsesTheTechnicianAndOriginalTime() {
        var item = decoder.decode(KEY, ASSIGNED.getBytes(UTF_8));
        assertThat(item.getId()).isEqualTo(ID);
        assertThat(item.getType()).isEqualTo(NotificationType.TICKET_ASSIGNED);
        assertThat(item.getRecipientId()).isEqualTo(5);
        assertThat(item.getCreatedAt()).isEqualTo(Instant.parse("2026-10-10T02:00:00Z"));
        assertThat(item.getMessage()).isEqualTo("Bạn đã được phân công xử lý phiếu #T-7: Sửa đèn");
        assertThat(item.isRead()).isFalse();
        assertThat(item.getReadAt()).isNull();
    }

    @Test
    void resolutionUsesReporterAndDoesNotExposePrivateDetails() {
        var item = decoder.decode(KEY, RESOLVED.getBytes(UTF_8));
        assertThat(item.getRecipientId()).isEqualTo(8);
        assertThat(item.getNotificationType()).isEqualTo("TICKET_RESOLVED");
        assertThat(item.getTitle()).isEqualTo("Phiếu T-7 đã được giải quyết");
        assertThat(item.getMessage()).isEqualTo("Phiếu #T-7 (Sửa đèn) đã được giải quyết.");
    }

    @Test
    void rejectsTombstonesOversizedRecordsAndWrongPartitionKeys() {
        assertThatThrownBy(() -> decoder.decode(KEY, null)).isInstanceOf(InvalidTicketEvent.class);
        assertThatThrownBy(() -> decoder.decode(KEY, new byte[65537])).isInstanceOf(InvalidTicketEvent.class);
        assertThatThrownBy(() -> decoder.decode(null, ASSIGNED.getBytes(UTF_8))).hasMessage("WRONG_PARTITION_KEY");
        assertThatThrownBy(() -> decoder.decode("8".getBytes(UTF_8), ASSIGNED.getBytes(UTF_8)))
                .hasMessage("WRONG_PARTITION_KEY");
    }

    static Stream<String> invalid() {
        return Stream.of("", "null", "[]", "{", ASSIGNED + "{}",
                ASSIGNED.replace(ID, "bad-uuid"), ASSIGNED.replace(ID, "1-1-1-1-1"),
                ASSIGNED.replace("TICKET_ASSIGNED", "TICKET_UNKNOWN"),
                ASSIGNED.replace(":7:31", ":7:32"),
                ASSIGNED.replace("\"payloadVersion\":1", "\"payloadVersion\":2"),
                ASSIGNED.replace("\"sequence\":10", "\"sequence\":0"),
                ASSIGNED.replace("\"ticketId\":7", "\"ticketId\":8"),
                ASSIGNED.replace("\"assignmentId\":31", "\"assignmentId\":null"),
                ASSIGNED.replace("\"technicianId\":5", "\"technicianId\":5.5"),
                ASSIGNED.replace("\"technicianId\":5", "\"technicianId\":\"5\""),
                ASSIGNED.replace("\"technicianId\":5", "\"technicianId\":5,\"technicianId\":6"),
                ASSIGNED.replace("\"technicianId\":5", "\"technicianId\":9223372036854775808"),
                ASSIGNED.replace("2026-10", "2026-13"), ASSIGNED.replace("T-7", " "),
                RESOLVED.replace("\"reporterId\":8", "\"reporterId\":-8"),
                RESOLVED.replace("\"historyId\":99", "\"historyId\":98"),
                RESOLVED.replace("FIXED", "UNKNOWN"), RESOLVED.replace("private details", " "));
    }

    @ParameterizedTest(name = "reject invalid envelope {index}")
    @MethodSource("invalid")
    void rejectsInvalidEnvelopeWithoutEchoingPayload(String raw) {
        assertThatThrownBy(() -> decoder.decode(KEY, raw.getBytes(UTF_8)))
                .isInstanceOf(InvalidTicketEvent.class).hasNoCause()
                .hasMessageMatching("[A-Z_]+");
    }

    @Test
    void rejectsDltLoops() {
        var config = new TicketConsumerConfiguration();
        assertThatThrownBy(() -> config.ticketErrorHandler(null, "events", "events", "audit", "audit.dlt"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> config.ticketErrorHandler(null, "events", "dlt", "audit", "events"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
