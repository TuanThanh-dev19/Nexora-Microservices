package com.nexora.ticket.outbox;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.MSSQLServerContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.ConfluentKafkaContainer;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexora.support.SqlOnlyTest;
import com.nexora.ticket.entity.ResolutionOutcome;
import com.nexora.ticket.entity.Ticket;
import com.nexora.ticket.entity.TicketAssignment;
import com.nexora.ticket.entity.TicketAction;
import com.nexora.ticket.entity.TicketStatus;
import com.nexora.ticket.service.TicketAuditWriter;
import com.nexora.ticket.service.TicketOutboxWriter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@SpringBootTest
@SqlOnlyTest
@Testcontainers
@EnabledIfEnvironmentVariable(named = "RUN_KAFKA_IT", matches = "(?i)true")
class TicketOutboxKafkaIntegrationTest {
    @Container
    static final MSSQLServerContainer<?> SQL = new MSSQLServerContainer<>(
            "mcr.microsoft.com/mssql/server:2022-CU26-ubuntu-22.04").acceptLicense();
    @Container
    static final ConfluentKafkaContainer KAFKA = new ConfluentKafkaContainer("confluentinc/cp-kafka:7.7.1");
    static final String TOPIC = "ticket-events";
    static final String AUDIT = "ticket-audit";

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", SQL::getJdbcUrl);
        registry.add("spring.datasource.username", SQL::getUsername);
        registry.add("spring.datasource.password", SQL::getPassword);
        registry.add("app.internal.service-key", () -> UUID.randomUUID().toString());
        registry.add("app.security.jwt-secret", () -> UUID.randomUUID().toString());
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        registry.add("app.outbox.enabled", () -> true);
        registry.add("app.outbox.topic", () -> TOPIC);
        registry.add("app.audit.enabled", () -> true);
        registry.add("app.audit.topic", () -> AUDIT);
        registry.add("app.outbox.poll-ms", () -> 3600000); // Drive each tick explicitly.
    }

    @Autowired @Qualifier("ticketPoller") TicketOutboxConfiguration.Poller poller;
    @Autowired @Qualifier("auditPoller") TicketOutboxConfiguration.Poller auditPoller;
    @Autowired TicketAuditWriter audit;
    @Autowired TicketOutboxPublisher publisher;
    @Autowired TicketOutboxStore store;
    @Autowired TicketOutboxWriter writer;
    @Autowired TransactionTemplate transactions;
    @Autowired JdbcTemplate db;
    @Autowired ObjectMapper json;

    private KafkaConsumer<String, String> consumer;

    @BeforeEach
    void setup() throws Exception {
        db.update("DELETE FROM dbo.ticket_outbox");
        db.update("DELETE FROM dbo.ticket_audit_outbox");
        Map<String, Object> config = Map.of("bootstrap.servers", KAFKA.getBootstrapServers());
        try (Admin admin = Admin.create(config)) {
            for (String name : List.of(TOPIC, AUDIT)) {
                if (!admin.listTopics().names().get(10, TimeUnit.SECONDS).contains(name)) {
                    admin.createTopics(List.of(new NewTopic(name, 3, (short) 1))).all().get(10, TimeUnit.SECONDS);
                }
            }
        }
        consumer = new KafkaConsumer<>(config, new StringDeserializer(), new StringDeserializer());
        var partitions = consumer.partitionsFor(TOPIC).stream()
                .map(p -> new TopicPartition(TOPIC, p.partition())).toList();
        consumer.assign(partitions);
        consumer.endOffsets(partitions).forEach(consumer::seek);
    }

    @AfterEach
    void close() {
        if (consumer != null) consumer.close();
    }

    private Ticket assign(long id) {
        Ticket ticket = mock(Ticket.class);
        when(ticket.getId()).thenReturn(id);
        when(ticket.getTicketNumber()).thenReturn("NX-" + id);
        when(ticket.getTitle()).thenReturn("Repair light");
        when(ticket.getReporterId()).thenReturn(21L);
        when(ticket.getResolutionOutcome()).thenReturn(ResolutionOutcome.FIXED);
        TicketAssignment assignment = mock(TicketAssignment.class);
        when(assignment.getId()).thenReturn(31L);
        when(assignment.getTechnicianId()).thenReturn(41L);
        writer.assigned(ticket, assignment, 51L);
        return ticket;
    }

    private List<ConsumerRecord<String, String>> receive(int count) {
        List<ConsumerRecord<String, String>> events = new ArrayList<>();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (events.size() < count && System.nanoTime() < deadline) {
            consumer.poll(Duration.ofMillis(250)).forEach(events::add);
        }
        assertThat(events).hasSize(count);
        return events;
    }

    @Test
    void upgradesPendingRowsWithoutChangingTheirKeysOrRetryState() {
        db.execute("CREATE DATABASE outbox_upgrade");
        var source = new DriverManagerDataSource(SQL.getJdbcUrl() + ";databaseName=outbox_upgrade",
                SQL.getUsername(), SQL.getPassword());
        Flyway.configure().dataSource(source).target("7").load().migrate();
        var legacy = new JdbcTemplate(source);
        legacy.update("""
                INSERT dbo.ticket_outbox(event_id,event_key,event_type,aggregate_id,payload_version,payload_json,
                    created_at,status,attempts)
                VALUES (NEWID(),'second','TICKET_RESOLVED',1,1,'{}','2026-01-01','PENDING',0),
                       (NEWID(),'first','TICKET_ASSIGNED',1,1,'{"assignmentId":1}','2026-01-01','FAILED',2)
                """);
        Flyway.configure().dataSource(source).load().migrate();
        assertThat(TicketOutboxStore.audit(legacy).backlog()).isZero();
        legacy.update("""
                INSERT dbo.ticket_outbox(event_id,event_key,event_type,aggregate_id,payload_version,payload_json)
                VALUES (NEWID(),'third','TICKET_ASSIGNED',1,1,'{}')
                """);
        assertThat(legacy.queryForList("SELECT event_key FROM dbo.ticket_outbox ORDER BY event_sequence", String.class))
                .containsExactly("first", "second", "third");
        assertThat(new TicketOutboxStore(legacy).claim().orElseThrow().attempt()).isEqualTo(3);
    }

    @Test
    void publishesCommittedEventsInOrderWithStableIdentityAndPayload() throws Exception {
        transactions.executeWithoutResult(tx -> {
            var ticket = assign(7);
            writer.resolved(ticket, 61L, 41L);
        });
        poller.poll();
        var events = receive(2);
        assertThat(events).extracting(ConsumerRecord::key).containsExactly("7", "7");
        assertThat(events.getLast().partition()).isEqualTo(events.getFirst().partition());
        var first = json.readTree(events.getFirst().value());
        var second = json.readTree(events.getLast().value());
        assertThat(first.required("eventKey").asText()).isEqualTo("TICKET_ASSIGNED:7:31");
        assertThat(first.required("eventId").asText()).isEqualToIgnoringCase(db.queryForObject(
                "SELECT event_id FROM dbo.ticket_outbox WHERE event_type='TICKET_ASSIGNED'", String.class));
        assertThat(first.required("payloadVersion").asInt()).isEqualTo(1);
        assertThat(first.required("payload").required("technicianId").asLong()).isEqualTo(41);
        assertThat(second.required("eventType").asText()).isEqualTo("TICKET_RESOLVED");
        assertThat(second.required("payload").required("reporterId").asLong()).isEqualTo(21);
        assertThat(second.required("sequence").asLong()).isGreaterThan(first.required("sequence").asLong());
        assertThat(db.queryForObject("""
                SELECT COUNT(*) FROM dbo.ticket_outbox
                WHERE status='PUBLISHED' AND published_at IS NOT NULL AND attempts=1
                """, Integer.class)).isEqualTo(2);
        assertThat(store.backlog()).isZero();
        assertThat(publisher.publishNext()).isFalse();
    }

    @Test
    void neverPublishesARolledBackAssignment() {
        transactions.executeWithoutResult(tx -> {
            assign(8);
            tx.setRollbackOnly();
        });
        assertThat(publisher.publishNext()).isFalse();
        assertThat(consumer.poll(Duration.ofMillis(500)).isEmpty()).isTrue();
    }

    @Test
    void auditRetryKeepsUuidAndDoesNotBlockNotificationsForTheSameTicket() throws Exception {
        Ticket ticket = assign(45);
        when(ticket.getStatus()).thenReturn(TicketStatus.UNDER_REVIEW);
        transactions.executeWithoutResult(tx ->
                audit.transition(ticket, 51, TicketAction.BEGIN_REVIEW, TicketStatus.SUBMITTED));
        var auditStore = auditPoller.store();
        String uuid = db.queryForObject("SELECT event_id FROM dbo.ticket_audit_outbox", String.class);
        var factory = new DefaultKafkaProducerFactory<String, String>(
                Map.of("bootstrap.servers", "127.0.0.1:1", "max.block.ms", 500),
                new StringSerializer(), new StringSerializer());
        try {
            var offline = new TicketOutboxPublisher(auditStore,
                    TicketOutboxConfiguration.ticketKafkaTemplate(factory), json, AUDIT);
            assertThat(offline.publishNext()).isFalse();
        } finally {
            factory.destroy();
        }
        assertThat(db.queryForObject("SELECT status FROM dbo.ticket_audit_outbox", String.class)).isEqualTo("FAILED");
        poller.poll();
        assertThat(receive(1).getFirst().key()).isEqualTo("45");
        assertThat(auditStore.backlog()).isOne();
        var partitions = consumer.partitionsFor(AUDIT).stream()
                .map(p -> new TopicPartition(AUDIT, p.partition())).toList();
        consumer.assign(partitions);
        consumer.endOffsets(partitions).forEach(consumer::seek);
        db.update("UPDATE dbo.ticket_audit_outbox SET next_attempt_at=SYSUTCDATETIME()");
        auditPoller.poll();
        var sent = receive(1).getFirst();
        assertThat(sent.key()).isEqualTo("45");
        var event = json.readTree(sent.value());
        assertThat(event.path("eventId").asText()).isEqualToIgnoringCase(uuid);
        assertThat(event.at("/payload/action").asText()).isEqualTo("BEGIN_REVIEW");
        assertThat(event.at("/payload/actorId").asLong()).isEqualTo(51);
        assertThat(auditStore.backlog()).isZero();
    }

    @Test
    void outageDefersRetriesAndBlocksOnlyTheAffectedTicket() throws Exception {
        writer.resolved(assign(9), 62L, 41L);
        var factory = new DefaultKafkaProducerFactory<String, String>(
                Map.of("bootstrap.servers", "127.0.0.1:1", "max.block.ms", 500),
                new StringSerializer(), new StringSerializer());
        try {
            var offline = new TicketOutboxPublisher(store,
                    TicketOutboxConfiguration.ticketKafkaTemplate(factory), json, TOPIC);
            assertThat(offline.publishNext()).isFalse();
        } finally {
            factory.destroy();
        }
        assertThat(db.queryForObject("""
                SELECT COUNT(*) FROM dbo.ticket_outbox WHERE status='FAILED' AND attempts=1
                    AND last_error IS NOT NULL AND next_attempt_at > SYSUTCDATETIME() AND published_at IS NULL
                """, Integer.class)).isOne();
        db.update("UPDATE dbo.ticket_outbox SET next_attempt_at=DATEADD(hour,1,SYSUTCDATETIME()) WHERE status='FAILED'");
        assign(10);
        poller.poll();
        assertThat(receive(1).getFirst().key()).isEqualTo("10");
        assertThat(store.backlog()).isEqualTo(2);
        db.update("UPDATE dbo.ticket_outbox SET next_attempt_at=SYSUTCDATETIME() WHERE status='FAILED'");
        poller.poll();
        var events = receive(2);
        assertThat(json.readTree(events.getFirst().value()).get("eventType").asText()).isEqualTo("TICKET_ASSIGNED");
        assertThat(json.readTree(events.getLast().value()).get("eventType").asText()).isEqualTo("TICKET_RESOLVED");
        assertThat(store.backlog()).isZero();
    }

    @Test
    void recoversAnAbandonedLeaseAndRejectsStaleCompletions() throws Exception {
        assign(11);
        var abandoned = store.claim().orElseThrow();
        assertThat(store.claim()).isEmpty();
        db.update("UPDATE dbo.ticket_outbox SET next_attempt_at=SYSUTCDATETIME()");
        var recovered = store.claim().orElseThrow();
        assertThat(recovered.attempt()).isEqualTo(2);
        assertThat(recovered.id()).isEqualTo(abandoned.id());
        assertThat(store.failed(abandoned, "late")).isFalse();
        assertThat(store.published(abandoned)).isFalse();
        db.update("UPDATE dbo.ticket_outbox SET next_attempt_at=SYSUTCDATETIME()");
        assertThat(publisher.publishNext()).isTrue();
        assertThat(json.readTree(receive(1).getFirst().value()).get("eventId").asText())
                .isEqualTo(abandoned.id().toString());
    }

    @Test
    void replaysTheSameEventIfSqlFailsAfterKafkaAcknowledgesIt() throws Exception {
        assign(13);
        db.execute("""
                ALTER TABLE dbo.ticket_outbox ADD CONSTRAINT reject_publish_for_test
                CHECK (status <> 'PUBLISHED')
                """);
        try {
            assertThatThrownBy(publisher::publishNext).isInstanceOf(DataIntegrityViolationException.class);
        } finally {
            db.execute("ALTER TABLE dbo.ticket_outbox DROP CONSTRAINT reject_publish_for_test");
        }
        var original = receive(1).getFirst();
        assertThat(store.claim()).isEmpty();
        db.update("UPDATE dbo.ticket_outbox SET next_attempt_at=SYSUTCDATETIME()");
        assertThat(publisher.publishNext()).isTrue();
        var replay = receive(1).getFirst();
        assertThat(replay.key()).isEqualTo(original.key());
        assertThat(replay.value()).isEqualTo(original.value());
        assertThat(store.backlog()).isZero();
    }

    @Test
    void competingPublishersClaimOnlyOnce() throws Exception {
        assign(12);
        var start = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            java.util.concurrent.Callable<Boolean> task = () -> {
                start.await(5, TimeUnit.SECONDS);
                return publisher.publishNext();
            };
            var first = pool.submit(task);
            var second = pool.submit(task);
            assertThat(List.of(first.get(30, TimeUnit.SECONDS), second.get(30, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(true, false);
        }
        assertThat(receive(1).getFirst().key()).isEqualTo("12");
        assertThat(store.backlog()).isZero();
    }
}
