package com.nexora.notification.event;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.support.LoggingProducerListener;
import org.springframework.util.Assert;
import org.springframework.util.backoff.FixedBackOff;

import com.fasterxml.jackson.databind.ObjectMapper;

import static java.nio.charset.StandardCharsets.UTF_8;

@Configuration(proxyBeanMethods = false)
@ConditionalOnExpression("${app.events.enabled:false} or ${app.audit.enabled:false}")
class TicketConsumerConfiguration {
    private static final Logger log = LoggerFactory.getLogger(TicketConsumerConfiguration.class);

    @Bean
    @ConditionalOnProperty(name = "app.events.enabled", havingValue = "true")
    NotificationInbox notificationInbox(MongoTemplate mongo) {
        return new NotificationInbox(mongo);
    }

    @Bean
    @ConditionalOnProperty(name = "app.events.enabled", havingValue = "true")
    TicketEventConsumer ticketEventConsumer(ObjectMapper json, NotificationInbox inbox,
            @Value("${app.events.group}") String group) {
        Assert.hasText(group, "A stable notification consumer group is required");
        return new TicketEventConsumer(new TicketEventDecoder(json), inbox);
    }

    @Bean
    @ConditionalOnProperty(name = "app.audit.enabled", havingValue = "true")
    TicketAuditConsumer ticketAuditConsumer(ObjectMapper json, MongoTemplate mongo,
            @Value("${app.audit.group}") String group, @Value("${app.events.group}") String inboxGroup) {
        Assert.hasText(group, "Audit consumer group is required");
        Assert.isTrue(!group.equals(inboxGroup), "Audit and notification groups must be distinct");
        return new TicketAuditConsumer(new TicketAuditDecoder(json), mongo);
    }

    @Bean
    static KafkaTemplate<byte[], byte[]> deadLetterTemplate(ProducerFactory<byte[], byte[]> factory) {
        var template = new KafkaTemplate<>(factory);
        var listener = new LoggingProducerListener<byte[], byte[]>();
        listener.setIncludeContents(false);
        template.setProducerListener(listener);
        return template;
    }

    @Bean
    DefaultErrorHandler ticketErrorHandler(KafkaTemplate<byte[], byte[]> kafka,
            @Value("${app.events.topic}") String source, @Value("${app.events.dlt}") String dlt,
            @Value("${app.audit.topic}") String audit, @Value("${app.audit.dlt}") String auditDlt) {
        var topics = java.util.List.of(source, dlt, audit, auditDlt);
        topics.forEach(topic -> Assert.hasText(topic, "Kafka topic is required"));
        Assert.isTrue(topics.stream().distinct().count() == 4, "Audit, inbox and DLT topics must be distinct");
        var routes = java.util.Map.of(source, dlt, audit, auditDlt);
        var handler = new DefaultErrorHandler((record, failure) -> {
            var destination = routes.get(record.topic());
            Assert.state(destination != null, "Unknown source topic");
            recover(kafka, destination, record, failure);
        }, new FixedBackOff(1000L, 2L));
        handler.addNotRetryableExceptions(InvalidTicketEvent.class);
        return handler;
    }

    // Rebuild headers from trusted metadata. Never forward arbitrary headers, exception text or stack traces.
    private static void recover(KafkaTemplate<byte[], byte[]> kafka, String topic,
            ConsumerRecord<?, ?> record, Exception failure) {
        String reason = "DELIVERY_FAILED";
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof InvalidTicketEvent invalid) {
                reason = invalid.getMessage();
                break;
            }
        }
        var deadLetter = new ProducerRecord<>(topic, (byte[]) record.key(), (byte[]) record.value());
        deadLetter.headers().add("source-topic", record.topic().getBytes(UTF_8))
                .add("source-partition", Integer.toString(record.partition()).getBytes(UTF_8))
                .add("source-offset", Long.toString(record.offset()).getBytes(UTF_8))
                .add("reason", reason.getBytes(UTF_8));
        try {
            // Throw on failure so the container seeks back instead of acknowledging a lost event.
            kafka.send(deadLetter).get(20, TimeUnit.SECONDS);
            log.warn("Ticket event sent to DLT, source={} partition={} offset={} reason={}",
                    record.topic(), record.partition(), record.offset(), reason);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("DLT publication interrupted", interrupted);
        } catch (ExecutionException | TimeoutException failed) {
            throw new IllegalStateException("DLT publication not confirmed", failed);
        }
    }
}
