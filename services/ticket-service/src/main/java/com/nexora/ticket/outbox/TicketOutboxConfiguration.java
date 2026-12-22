package com.nexora.ticket.outbox;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.kafka.support.LoggingProducerListener;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

import com.fasterxml.jackson.databind.ObjectMapper;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "app.outbox.enabled", havingValue = "true")
@EnableScheduling
class TicketOutboxConfiguration {
    @Bean
    static KafkaTemplate<String, String> ticketKafkaTemplate(ProducerFactory<String, String> factory) {
        var template = new KafkaTemplate<>(factory);
        var listener = new LoggingProducerListener<String, String>();
        listener.setIncludeContents(false);
        template.setProducerListener(listener);
        return template;
    }

    @Bean
    TicketOutboxPublisher ticketPublisher(TicketOutboxStore store, KafkaTemplate<String, String> kafka,
                                          ObjectMapper json, @Value("${app.outbox.topic}") String topic) {
        return new TicketOutboxPublisher(store, kafka, json, topic);
    }

    @Bean
    Poller ticketPoller(TicketOutboxPublisher publisher, TicketOutboxStore store,
                        @Value("${app.outbox.warn-backlog}") long threshold) {
        return new Poller(publisher, store, threshold);
    }

    record Poller(TicketOutboxPublisher publisher, TicketOutboxStore store, long threshold) {
        private static final Logger log = LoggerFactory.getLogger(Poller.class);

        @Scheduled(initialDelayString = "${app.outbox.poll-ms}", fixedDelayString = "${app.outbox.poll-ms}")
        void poll() {
            for (int i = 0; i < 50 && !Thread.currentThread().isInterrupted(); i++) {
                if (!publisher.publishNext()) break;
            }
        }

        @Scheduled(fixedDelay = 60000)
        void checkBacklog() {
            long pending = store.backlog();
            if (pending >= threshold) {
                log.warn("Ticket outbox backlog is {} events (threshold {})", pending, threshold);
            }
        }
    }
}
