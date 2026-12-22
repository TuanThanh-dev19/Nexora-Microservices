package com.nexora.notification.event;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataAccessException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.testcontainers.containers.MongoDBContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.ConfluentKafkaContainer;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mongodb.client.MongoClient;
import com.nexora.notification.document.NotificationDocument;
import com.nexora.notification.service.NotificationService;

import static com.nexora.notification.event.TicketEvents.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@SpringBootTest
@Testcontainers
@Import(TicketConsumerIntegrationTest.Topics.class)
@EnabledIfEnvironmentVariable(named = "RUN_KAFKA_IT", matches = "(?i)true")
class TicketConsumerIntegrationTest {
    private static final String SOURCE = "ticket-events";
    private static final String DLT = "ticket-dlt";
    private static final String GROUP = "notification-it";
    private static final String AUDIT = "ticket-audit";
    private static final String AUDIT_DLT = "audit-dlt";
    private static final String AUDIT_GROUP = "audit-it";
    private static final TopicPartition PARTITION = new TopicPartition(SOURCE, 0);
    private static final Duration WAIT = Duration.ofSeconds(30);

    @Container
    static final MongoDBContainer MONGO = new MongoDBContainer("mongo:8.0");
    @Container
    static final ConfluentKafkaContainer KAFKA = new ConfluentKafkaContainer("confluentinc/cp-kafka:7.7.1");

    @TestConfiguration(proxyBeanMethods = false)
    static class Topics {
        @Bean
        KafkaAdmin.NewTopics testTopics() {
            return new KafkaAdmin.NewTopics(new NewTopic(SOURCE, 1, (short) 1), new NewTopic(DLT, 1, (short) 1),
                    new NewTopic(AUDIT, 1, (short) 1), new NewTopic(AUDIT_DLT, 1, (short) 1));
        }
    }

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) {
        registry.add("app.security.jwt-secret", () -> UUID.randomUUID().toString());
        registry.add("app.internal.service-key", () -> UUID.randomUUID().toString());
        registry.add("spring.data.mongodb.uri", () -> MONGO.getReplicaSetUrl("consumer_test"));
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        registry.add("app.events.enabled", () -> true);
        registry.add("app.events.topic", () -> SOURCE);
        registry.add("app.events.dlt", () -> DLT);
        registry.add("app.events.group", () -> GROUP);
        registry.add("app.audit.enabled", () -> true);
        registry.add("app.audit.topic", () -> AUDIT);
        registry.add("app.audit.group", () -> AUDIT_GROUP);
        registry.add("app.audit.dlt", () -> AUDIT_DLT);
    }

    @Autowired MongoTemplate mongo;
    @Autowired ObjectMapper json;
    @Autowired NotificationService service;
    @Autowired KafkaListenerEndpointRegistry registry;
    @MockitoSpyBean KafkaTemplate<byte[], byte[]> kafka;
    @MockitoSpyBean NotificationInbox inbox;
    @MockitoSpyBean TicketAuditConsumer auditConsumer;
    private KafkaConsumer<byte[], byte[]> deadLetters;
    private Admin admin;

    @BeforeEach
    void reset() {
        mongo.getCollection("notifications").deleteMany(new Document());
        mongo.getCollection("notifications_quarantine").deleteMany(new Document());
        mongo.getCollection("audit_events").deleteMany(new Document());
        admin = Admin.create(Map.of("bootstrap.servers", KAFKA.getBootstrapServers()));
        deadLetters = new KafkaConsumer<>(Map.of("bootstrap.servers", KAFKA.getBootstrapServers(),
                "enable.auto.commit", false), new ByteArrayDeserializer(), new ByteArrayDeserializer());
        var partitions = List.of(new TopicPartition(DLT, 0), new TopicPartition(AUDIT_DLT, 0));
        deadLetters.assign(partitions);
        deadLetters.seekToEnd(partitions);
        partitions.forEach(deadLetters::position);
    }

    @AfterEach
    void close() {
        deadLetters.close();
        admin.close();
    }

    private long publish(String event) throws Exception {
        return kafka.send(SOURCE, KEY, event == null ? null : event.getBytes(UTF_8))
                .get(20, TimeUnit.SECONDS).getRecordMetadata().offset();
    }

    private long position() throws Exception {
        return position(GROUP, PARTITION);
    }

    private long position(String group, TopicPartition partition) throws Exception {
        var offsets = admin.listConsumerGroupOffsets(group).partitionsToOffsetAndMetadata().get(5, TimeUnit.SECONDS);
        return offsets.containsKey(partition) ? offsets.get(partition).offset() : 0;
    }

    private long publishAudit(String event) throws Exception {
        return kafka.send(AUDIT, KEY, event.getBytes(UTF_8)).get(15, TimeUnit.SECONDS).getRecordMetadata().offset();
    }

    private void auditCommitted(long offset) {
        await().atMost(WAIT).until(() -> position(AUDIT_GROUP, new TopicPartition(AUDIT, 0)) == offset + 1);
    }

    @Test
    void storesAllNineActionsAndReplaysWithoutChangingLegacyOrInbox() throws Exception {
        var collection = mongo.getCollection("audit_events");
        var legacy = new Document("_id", new ObjectId()).append("legacySqlId", 91L).append("reason", "legacy");
        collection.insertOne(legacy);
        var events = TicketAuditDecoderTest.valid().toList();
        for (String event : events) publishAudit(event);
        var container = registry.getListenerContainer("ticketAudit");
        auditCommitted(publishAudit(events.getFirst()));
        container.stop();
        long last = -1;
        try {
            for (String event : events.reversed()) last = publishAudit(event);
        } finally {
            container.start();
        }
        auditCommitted(last);
        assertThat(collection.countDocuments()).isEqualTo(10);
        assertThat(collection.find(new Document("legacySqlId", 91L)).first()).isEqualTo(legacy);
        for (String event : events) {
            var expected = new TicketAuditDecoder(json).decode(KEY, event.getBytes(UTF_8));
            assertThat(collection.find(new Document("_id", expected.get("_id"))).first()).isEqualTo(expected);
        }
        assertThat(collection.listIndexes().into(new java.util.ArrayList<>())).hasSize(4);
        assertThat(mongo.getCollection("notifications").countDocuments()).isZero();
        assertThat(deadLetters.poll(Duration.ofMillis(500)).isEmpty()).isTrue();
    }

    @Test
    void conflictingUuidAndInvalidAuditUseOnlyTheAuditDlt() throws Exception {
        var original = TicketAuditDecoderTest.valid().findFirst().orElseThrow();
        auditCommitted(publishAudit(original));
        var changed = original.replace("\"actorId\":3", "\"actorId\":6");
        long offset = publishAudit(changed);
        auditCommitted(offset);
        var conflict = deadLetters.poll(Duration.ofSeconds(10)).iterator().next();
        assertThat(conflict.topic()).isEqualTo(AUDIT_DLT);
        assertThat(conflict.headers().lastHeader("reason").value()).isEqualTo("AUDIT_CONFLICT".getBytes(UTF_8));
        assertThat(conflict.headers().lastHeader("source-offset").value())
                .isEqualTo(Long.toString(offset).getBytes(UTF_8));
        auditCommitted(publishAudit("{"));
        var invalid = deadLetters.poll(Duration.ofSeconds(10)).iterator().next();
        assertThat(invalid.topic()).isEqualTo(AUDIT_DLT);
        assertThat(invalid.headers().lastHeader("source-topic").value()).isEqualTo(AUDIT.getBytes(UTF_8));
        var collection = mongo.getCollection("audit_events");
        assertThat(collection.countDocuments()).isOne();
        assertThat(collection.find().first().getLong("actorId")).isEqualTo(3);
    }

    @Test
    void retriesAuditAfterLostWriteAcknowledgement() throws Exception {
        doAnswer(call -> {
            call.callRealMethod();
            throw new DataAccessResourceFailureException("lost acknowledgement");
        }).doCallRealMethod().when(auditConsumer).consume(any());
        auditCommitted(publishAudit(TicketAuditDecoderTest.valid().findFirst().orElseThrow()));
        verify(auditConsumer, times(2)).consume(any());
        assertThat(mongo.getCollection("audit_events").countDocuments()).isOne();
        assertThat(deadLetters.poll(Duration.ofMillis(500)).isEmpty()).isTrue();
    }

    @Test
    void pausedMongoDoesNotAcknowledgeAnUnwrittenAudit() throws Exception {
        var failed = new CountDownLatch(1);
        doAnswer(call -> {
            try {
                return call.callRealMethod();
            } catch (DataAccessException unavailable) {
                failed.countDown();
                throw unavailable;
            }
        }).when(auditConsumer).consume(any());
        var docker = MONGO.getDockerClient();
        var event = TicketAuditDecoderTest.valid().findFirst().orElseThrow();
        docker.pauseContainerCmd(MONGO.getContainerId()).exec();
        long offset;
        try {
            offset = publishAudit(event);
            assertThat(failed.await(20, TimeUnit.SECONDS)).isTrue();
            assertThat(position(AUDIT_GROUP, new TopicPartition(AUDIT, 0))).isEqualTo(offset);
        } finally {
            docker.unpauseContainerCmd(MONGO.getContainerId()).exec();
        }
        auditCommitted(offset);
        assertThat(mongo.getCollection("audit_events").countDocuments()).isOne();
    }

    @Test
    void exhaustedAuditRetriesPreserveOriginalBytesForReplay() throws Exception {
        var unavailable = new DataAccessResourceFailureException("database unavailable");
        doThrow(unavailable, unavailable, unavailable).doCallRealMethod().when(auditConsumer).consume(any());
        var event = TicketAuditDecoderTest.valid().findFirst().orElseThrow();
        auditCommitted(publishAudit(event));
        verify(auditConsumer, times(3)).consume(any());
        var failed = deadLetters.poll(Duration.ofSeconds(10)).iterator().next();
        assertThat(failed.topic()).isEqualTo(AUDIT_DLT);
        assertThat(failed.key()).isEqualTo(KEY);
        assertThat(failed.value()).isEqualTo(event.getBytes(UTF_8));
        assertThat(failed.headers().lastHeader("reason").value()).isEqualTo("DELIVERY_FAILED".getBytes(UTF_8));
        assertThat(mongo.getCollection("audit_events").countDocuments()).isZero();
        auditCommitted(publishAudit(new String(failed.value(), UTF_8)));
        assertThat(mongo.getCollection("audit_events").countDocuments()).isOne();
    }

    @Test
    void auditDltOutageHoldsOnlyItsOwnOffsetUntilRecovery() throws Exception {
        var attempts = new AtomicInteger();
        var blocked = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        doAnswer(call -> {
            if (attempts.incrementAndGet() == 1) {
                return CompletableFuture.failedFuture(new IllegalStateException("audit DLT unavailable"));
            }
            blocked.countDown();
            if (!release.await(20, TimeUnit.SECONDS)) throw new IllegalStateException("test timeout");
            return call.callRealMethod();
        }).when(kafka).send(argThat((ProducerRecord<byte[], byte[]> record) -> AUDIT_DLT.equals(record.topic())));
        long offset = publishAudit("{");
        try {
            assertThat(blocked.await(15, TimeUnit.SECONDS)).isTrue();
            assertThat(position(AUDIT_GROUP, new TopicPartition(AUDIT, 0))).isEqualTo(offset);
            committed(publish(ASSIGNED));
            assertThat(service.getUnreadCount(5)).isOne();
        } finally {
            release.countDown();
        }
        auditCommitted(offset);
        assertThat(deadLetters.poll(Duration.ofSeconds(10)).iterator().next().topic()).isEqualTo(AUDIT_DLT);
    }

    private void committed(long offset) {
        await().atMost(WAIT).until(() -> position() == offset + 1);
    }

    private ConsumerRecord<byte[], byte[]> deadLetter(long offset, String reason) {
        var records = deadLetters.poll(Duration.ofSeconds(15));
        assertThat(records.count()).isOne();
        var record = records.iterator().next();
        assertThat(record.key()).isEqualTo(KEY);
        assertThat(record.headers().lastHeader("reason").value()).isEqualTo(reason.getBytes(UTF_8));
        assertThat(record.headers().lastHeader("source-topic").value()).isEqualTo(SOURCE.getBytes(UTF_8));
        assertThat(record.headers().lastHeader("source-partition").value()).isEqualTo("0".getBytes(UTF_8));
        assertThat(record.headers().lastHeader("source-offset").value())
                .isEqualTo(Long.toString(offset).getBytes(UTF_8));
        return record;
    }

    @Test
    void refusesToConsumeWithANonUniqueBusinessKey(@Autowired MongoClient client) {
        var unsafe = new MongoTemplate(client, "missing_unique_index");
        unsafe.getCollection("notifications").createIndex(new Document("eventKey", 1));
        assertThatThrownBy(() -> new NotificationInbox(unsafe))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("unique eventKey");
    }

    @Test
    void restartAndRepeatedBusinessKeyKeepTheFirstReadTimestamp() throws Exception {
        committed(publish(ASSIGNED));
        var read = service.markRead(ID, 5);
        assertThat(read.getReadAt()).isNotNull();
        var container = registry.getListenerContainer("ticketNotifications");
        container.stop();
        long replay;
        try {
            publish(ASSIGNED);
            replay = publish(ASSIGNED.replace(ID, UUID.randomUUID().toString()));
        } finally {
            container.start();
        }
        committed(replay);
        assertThat(service.getUnreadCount(5)).isZero();
        var items = service.getNotifications(5, 0, 10, false).content();
        assertThat(items).hasSize(1);
        assertThat(items.getFirst().getReadAt()).isEqualTo(read.getReadAt());
        assertThat(deadLetters.poll(Duration.ofMillis(500)).isEmpty()).isTrue();
    }

    @Test
    void delayedAssignmentDoesNotRemoveResolutionOrChangeDisplayOrder() throws Exception {
        publish(RESOLVED.replace("\"reporterId\":8", "\"reporterId\":5"));
        committed(publish(ASSIGNED));
        assertThat(service.getNotifications(5, 0, 10, false).content())
                .extracting(NotificationDocument::getEventKey)
                .containsExactly("TICKET_RESOLVED:7:99", "TICKET_ASSIGNED:7:31");
    }

    @Test
    void concurrentDuplicateDeliveryHasOneWinner() throws Exception {
        int parallel = 12;
        var barrier = new CyclicBarrier(parallel);
        var decoder = new TicketEventDecoder(json);
        try (var pool = Executors.newFixedThreadPool(parallel)) {
            var jobs = java.util.stream.IntStream.range(0, parallel).mapToObj(i -> pool.submit(() -> {
                var item = decoder.decode(KEY, ASSIGNED.getBytes(UTF_8));
                barrier.await(10, TimeUnit.SECONDS);
                inbox.deliver(item);
                return true;
            })).toList();
            for (var job : jobs) assertThat(job.get(15, TimeUnit.SECONDS)).isTrue();
        }
        assertThat(service.getUnreadCount(5)).isOne();
    }

    @Test
    void replayMatchesMigratedObjectIdWithoutReplacingIt() throws Exception {
        var item = new TicketEventDecoder(json).decode(KEY, ASSIGNED.getBytes(UTF_8));
        var original = new Document();
        mongo.getConverter().write(item, original);
        original.put("_id", new ObjectId());
        mongo.getCollection("notifications").insertOne(original);
        committed(publish(ASSIGNED));
        assertThat(mongo.getCollection("notifications").find().into(new java.util.ArrayList<>()))
                .containsExactly(original);
        assertThat(deadLetters.poll(Duration.ofMillis(500)).isEmpty()).isTrue();
    }

    @Test
    void quarantinedKeyCannotBeReassignedEvenWithANewUuid() throws Exception {
        mongo.getCollection("notifications_quarantine").insertOne(new Document("eventKey", "TICKET_ASSIGNED:7:31"));
        long offset = publish(ASSIGNED);
        committed(offset);
        deadLetter(offset, "QUARANTINED_KEY");
        assertThat(service.getUnreadCount(5)).isZero();
    }

    @Test
    void conflictingRecipientAndReusedEventIdAreNotDuplicates() throws Exception {
        committed(publish(ASSIGNED));
        long conflict = publish(ASSIGNED.replace("\"technicianId\":5", "\"technicianId\":6"));
        committed(conflict);
        deadLetter(conflict, "EVENT_CONFLICT");
        long reused = publish(RESOLVED.replace(json.readTree(RESOLVED).get("eventId").asText(), ID));
        committed(reused);
        deadLetter(reused, "EVENT_CONFLICT");
        assertThat(service.getUnreadCount(5)).isOne();
        assertThat(service.getUnreadCount(6)).isZero();
        assertThat(service.getUnreadCount(8)).isZero();
    }

    @Test
    void poisonRecordsGoToDltAndDoNotBlockTheNextRecord() throws Exception {
        var bad = new ProducerRecord<>(SOURCE, KEY, new byte[] {(byte) 0xff});
        bad.headers().add("private", KEY);
        long offset = kafka.send(bad).get(10, TimeUnit.SECONDS).getRecordMetadata().offset();
        committed(offset);
        var record = deadLetter(offset, "INVALID_ENVELOPE");
        assertThat(record.value()).isEqualTo(bad.value());
        assertThat(record.headers().lastHeader("private")).isNull();
        long tombstone = publish(null);
        committed(tombstone);
        assertThat(deadLetter(tombstone, "INVALID_SIZE").value()).isNull();
        committed(publish(RESOLVED));
        verify(inbox, times(1)).deliver(any());
        assertThat(service.getUnreadCount(8)).isOne();
    }

    @Test
    void brokerPauseDelaysAcknowledgementAndResumesWithoutLoss() throws Exception {
        // Warm the metadata cache so send itself does not need a metadata lookup.
        committed(publish(ASSIGNED));
        var docker = KAFKA.getDockerClient();
        docker.pauseContainerCmd(KAFKA.getContainerId()).exec();
        CompletableFuture<SendResult<byte[], byte[]>> send;
        try {
            send = kafka.send(SOURCE, KEY, RESOLVED.getBytes(UTF_8));
            assertThatThrownBy(() -> send.get(1, TimeUnit.SECONDS)).isInstanceOf(TimeoutException.class);
            assertThat(service.getUnreadCount(8)).isZero();
        } finally {
            docker.unpauseContainerCmd(KAFKA.getContainerId()).exec();
        }
        committed(send.get(15, TimeUnit.SECONDS).getRecordMetadata().offset());
        assertThat(service.getUnreadCount(8)).isOne();
    }

    @Test
    void mongoPauseKeepsOffsetUntilDatabaseRecovers() throws Exception {
        committed(publish(ASSIGNED));
        var failed = new CountDownLatch(1);
        doAnswer(call -> {
            try {
                return call.callRealMethod();
            } catch (DataAccessException unavailable) {
                failed.countDown();
                throw unavailable;
            }
        }).when(inbox).deliver(any());
        var docker = MONGO.getDockerClient();
        docker.pauseContainerCmd(MONGO.getContainerId()).exec();
        long offset;
        try {
            offset = publish(RESOLVED);
            assertThat(failed.await(20, TimeUnit.SECONDS)).isTrue();
            assertThat(position()).isEqualTo(offset);
        } finally {
            docker.unpauseContainerCmd(MONGO.getContainerId()).exec();
        }
        committed(offset);
        assertThat(service.getUnreadCount(8)).isOne();
    }

    @Test
    void retriesAfterUnknownMongoWriteOutcomeDoNotDuplicateTheInsert() throws Exception {
        doAnswer(call -> {
            call.callRealMethod();
            throw new DataAccessResourceFailureException("connection lost after insert");
        }).doCallRealMethod().when(inbox).deliver(any());
        committed(publish(ASSIGNED));
        verify(inbox, times(2)).deliver(any());
        assertThat(service.getUnreadCount(5)).isOne();
    }

    @Test
    void exhaustedRetriesCanBeReplayedFromDltAfterRecovery() throws Exception {
        doThrow(new DataAccessResourceFailureException("unavailable")).doThrow(
                new DataAccessResourceFailureException("unavailable")).doThrow(
                new DataAccessResourceFailureException("unavailable")).doCallRealMethod().when(inbox).deliver(any());
        long offset = publish(RESOLVED);
        committed(offset);
        verify(inbox, times(3)).deliver(any());
        var failed = deadLetter(offset, "DELIVERY_FAILED");
        assertThat(service.getUnreadCount(8)).isZero();
        committed(publish(new String(failed.value(), UTF_8)));
        assertThat(service.getUnreadCount(8)).isOne();
    }

    @Test
    void failedDltSendDoesNotAdvanceTheSourceOffset() throws Exception {
        var attempts = new AtomicInteger();
        var blocked = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        doAnswer(call -> {
            if (attempts.incrementAndGet() == 1) {
                return CompletableFuture.failedFuture(new IllegalStateException("DLT unavailable"));
            }
            blocked.countDown();
            if (!release.await(15, TimeUnit.SECONDS)) throw new IllegalStateException("test timeout");
            return call.callRealMethod();
        }).when(kafka).send(argThat((ProducerRecord<byte[], byte[]> record) -> DLT.equals(record.topic())));
        committed(publish(ASSIGNED));
        long offset = publish("{");
        try {
            assertThat(blocked.await(15, TimeUnit.SECONDS)).isTrue();
            assertThat(position()).isEqualTo(offset);
        } finally {
            release.countDown();
        }
        committed(offset);
        deadLetter(offset, "INVALID_ENVELOPE");
    }
}
