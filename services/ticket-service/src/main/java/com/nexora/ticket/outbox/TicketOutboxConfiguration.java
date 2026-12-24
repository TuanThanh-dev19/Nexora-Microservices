package com.nexora.ticket.outbox;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.kafka.support.LoggingProducerListener;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.util.Assert;

import com.fasterxml.jackson.databind.ObjectMapper;

@Configuration(proxyBeanMethods = false)
@ConditionalOnExpression("${app.outbox.enabled:false} or ${app.audit.enabled:false}")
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
    @ConditionalOnProperty(name = "app.outbox.enabled", havingValue = "true")
    TicketOutboxPublisher ticketPublisher(TicketOutboxStore store, KafkaTemplate<String, String> kafka,
                                          ObjectMapper json, @Value("${app.outbox.topic}") String topic) {
        return new TicketOutboxPublisher(store, kafka, json, topic);
    }

    @Bean
    @ConditionalOnProperty(name = "app.outbox.enabled", havingValue = "true")
    Poller ticketPoller(TicketOutboxPublisher publisher, TicketOutboxStore store,
                        @Value("${app.outbox.warn-backlog}") long threshold) {
        return new Poller(publisher, store, threshold, "notification");
    }

    @Bean
    @ConditionalOnProperty(name = "app.audit.enabled", havingValue = "true")
    Poller auditPoller(JdbcTemplate jdbc, KafkaTemplate<String, String> kafka, ObjectMapper json,
                       @Value("${app.audit.topic}") String topic, @Value("${app.outbox.topic}") String notifications,
                       @Value("${app.outbox.warn-backlog}") long threshold) {
        Assert.hasText(topic, "Audit topic is required");
        Assert.isTrue(!topic.equals(notifications), "Separate audit and notification topics are required");
        var store = TicketOutboxStore.audit(jdbc);
        return new Poller(new TicketOutboxPublisher(store, kafka, json, topic), store, threshold, "audit");
    }

    record Poller(TicketOutboxPublisher publisher, TicketOutboxStore store, long threshold, String stream) {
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
                log.warn("Ticket {} outbox backlog is {} events (threshold {})", stream, pending, threshold);
            }
        }
    }
}
