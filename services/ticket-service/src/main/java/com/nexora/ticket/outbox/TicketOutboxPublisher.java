package com.nexora.ticket.outbox;

import java.time.OffsetDateTime;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexora.ticket.outbox.TicketOutboxStore.Claim;

class TicketOutboxPublisher {
    private static final Logger log = LoggerFactory.getLogger(TicketOutboxPublisher.class);

    record Event(UUID eventId, String eventKey, String eventType, long aggregateId, long sequence,
                 int payloadVersion, OffsetDateTime createdAt, JsonNode payload) {}

    private final TicketOutboxStore store;
    private final KafkaTemplate<String, String> kafka;
    private final ObjectMapper json;
    private final String topic;

    TicketOutboxPublisher(TicketOutboxStore store, KafkaTemplate<String, String> kafka, ObjectMapper json,
                          String topic) {
        this.store = store;
        this.kafka = kafka;
        this.json = json;
        this.topic = topic;
    }

    boolean publishNext() {
        var candidate = store.claim();
        if (candidate.isEmpty()) return false;
        Claim row = candidate.get();
        try {
            Event event = new Event(row.id(), row.key(), row.type(), row.ticketId(), row.sequence(),
                    row.payloadVersion(), row.createdAt(), json.readTree(row.payload()));
            // The key selects the ticket's partition. Wait for the broker outside any SQL transaction.
            kafka.send(topic, Long.toString(row.ticketId()), json.writeValueAsString(event))
                    .get(20, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            // Leave the lease to recover: the broker may already have accepted this send.
            return false;
        } catch (JsonProcessingException | ExecutionException | TimeoutException | RuntimeException failure) {
            Throwable cause = failure instanceof ExecutionException ? failure.getCause() : failure;
            String reason = cause.getClass().getSimpleName();
            boolean recorded = store.failed(row, reason);
            log.warn("Ticket event {} attempt {} failed ({}), retry recorded={}",
                    row.id(), row.attempt(), reason, recorded);
            return false;
        }
        if (!store.published(row)) {
            log.warn("Expired claim after acknowledgement for Ticket event {} attempt {}", row.id(), row.attempt());
        }
        return true;
    }
}
