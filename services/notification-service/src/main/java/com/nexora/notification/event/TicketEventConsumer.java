package com.nexora.notification.event;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;

final class TicketEventConsumer {
    private final TicketEventDecoder decoder;
    private final NotificationInbox inbox;

    TicketEventConsumer(TicketEventDecoder decoder, NotificationInbox inbox) {
        this.decoder = decoder;
        this.inbox = inbox;
    }

    @KafkaListener(id = "ticketNotifications", topics = "${app.events.topic}", groupId = "${app.events.group}")
    public void consume(ConsumerRecord<byte[], byte[]> record) {
        inbox.deliver(decoder.decode(record.key(), record.value()));
    }
}
