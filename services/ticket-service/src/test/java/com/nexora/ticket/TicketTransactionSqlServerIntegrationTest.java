package com.nexora.ticket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.MSSQLServerContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.fasterxml.jackson.databind.node.TextNode;
import com.nexora.catalog.CatalogClient;
import com.nexora.catalog.CatalogClient.LocationReference;
import com.nexora.category.service.CategoryService;
import com.nexora.common.exception.BusinessRuleException;
import com.nexora.common.exception.StaleWriteException;
import com.nexora.identity.IdentityClient;
import com.nexora.identity.IdentityClient.UserIdentity;
import com.nexora.support.SqlOnlyTest;
import com.nexora.ticket.dto.request.AddWorkLogRequest;
import com.nexora.ticket.dto.request.AssignTicketRequest;
import com.nexora.ticket.dto.request.CloseTicketRequest;
import com.nexora.ticket.dto.request.ReviewTicketRequest;
import com.nexora.ticket.dto.request.CreateTicketRequest;
import com.nexora.ticket.dto.request.ReassignTicketRequest;
import com.nexora.ticket.dto.request.ResolveTicketRequest;
import com.nexora.ticket.dto.request.StartTicketRequest;
import com.nexora.ticket.entity.ResolutionOutcome;
import com.nexora.ticket.entity.WorkLogType;
import com.nexora.ticket.service.TicketCreateService;
import com.nexora.ticket.service.TicketSubmissionException;
import com.nexora.ticket.service.TicketWorkflowService;

@SpringBootTest
@SqlOnlyTest
@Testcontainers
@EnabledIfEnvironmentVariable(named = "RUN_SQLSERVER_IT", matches = "(?i)true")
class TicketTransactionSqlServerIntegrationTest {
    @Container
    static final MSSQLServerContainer<?> SQL = new MSSQLServerContainer<>(
            "mcr.microsoft.com/mssql/server:2022-CU26-ubuntu-22.04").acceptLicense();
    @TempDir static Path root;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", SQL::getJdbcUrl);
        registry.add("spring.datasource.username", SQL::getUsername);
        registry.add("spring.datasource.password", SQL::getPassword);
        registry.add("app.file-storage.root", () -> root.toString());
        registry.add("app.internal.service-key", () -> UUID.randomUUID().toString());
        registry.add("app.security.jwt-secret", () -> UUID.randomUUID().toString());
    }

    @Autowired JdbcTemplate db;
    @Autowired TransactionTemplate transactions;
    @Autowired TicketWorkflowService workflow;
    @Autowired TicketCreateService submissions;
    @Autowired CategoryService categories;
    @MockitoBean IdentityClient identity;
    @MockitoBean CatalogClient catalog;

    private static final LocationReference ROOM = new LocationReference(1L, "R1", "Room", "ROOM", null, true);
    private SqlServerContention race;
    private long category;
    private long form;
    private long tech;

    // Each test owns its category and technician. Assertions read committed data outside service transactions.
    @BeforeEach
    void setup() {
        race = new SqlServerContention(db, transactions);
        category = db.queryForObject("""
                INSERT dbo.incident_categories(code,name) OUTPUT INSERTED.id VALUES (?, 'Network')
                """, Long.class, UUID.randomUUID().toString());
        form = db.queryForObject("""
                INSERT dbo.category_form_versions(category_id,version_number,form_status,published_at)
                OUTPUT INSERTED.id VALUES (?,1,'PUBLISHED',SYSUTCDATETIME())
                """, Long.class, category);
        db.update("""
                INSERT dbo.field_definitions(form_version_id,field_key,label,field_type,required,display_order)
                VALUES (?,'device','Device','TEXT',1,1)
                """, form);
        tech = 100 + 2 * category;
        technician(tech);
        when(identity.get(2)).thenReturn(user(2, "REQUESTER"));
        when(identity.get(3)).thenReturn(user(3, "MANAGER"));
        when(catalog.locationAncestry(1L)).thenReturn(List.of(ROOM));
        when(catalog.locations(List.of(1L))).thenReturn(List.of(ROOM));
        when(catalog.validateTicket(1L, null)).thenReturn(new CatalogClient.TicketReferences(ROOM, null));
    }

    private void technician(long id) {
        db.update("INSERT dbo.technician_profiles(technician_id,max_active_tickets) VALUES (?,1)", id);
        db.update("INSERT dbo.technician_service_areas(technician_id,location_id) VALUES (?,1)", id);
        when(identity.get(id)).thenReturn(user(id, "TECHNICIAN"));
    }

    private static UserIdentity user(long id, String role) {
        return new UserIdentity(id, null, "User " + id, "ACTIVE", List.of(role), 1L);
    }

    private static Jwt actor(long id) {
        return Jwt.withTokenValue("test").header("alg", "none").subject(Long.toString(id)).build();
    }

    private long reviewed() {
        return db.queryForObject("""
                INSERT dbo.tickets(ticket_number,reporter_id,category_id,form_version_id,location_id,
                    title,description,ticket_status)
                OUTPUT INSERTED.id VALUES (?,2,?,?,1,'Network','Router','UNDER_REVIEW')
                """, Long.class, "NX-" + UUID.randomUUID().toString().substring(0, 20), category, form);
    }

    private void assign(long id, long technician) {
        workflow.assign(actor(3), id, new AssignTicketRequest(0L, technician));
    }

    private void log(long id, String content) {
        workflow.addWorkLog(actor(tech), id, new AddWorkLogRequest(2L, WorkLogType.PROGRESS,
                content, OffsetDateTime.parse("2026-10-01T11:00:00Z"), null, 5));
    }

    private void state(long id, String status, long version) {
        assertThat(db.queryForMap("SELECT ticket_status,version FROM dbo.tickets WHERE id=?", id))
                .containsEntry("ticket_status", status).containsEntry("version", version);
    }

    private void assignedOnce(long id) {
        assertThat(audits(id)).containsExactly("ASSIGN");
        state(id, "ASSIGNED", 1);
        assertThat(db.queryForList("""
                SELECT technician_id FROM dbo.ticket_assignments WHERE ticket_id=? AND ended_at IS NULL
                """, Long.class, id)).containsExactly(tech);
        assertThat(history(id)).containsExactly("ASSIGN");
        assertThat(events(id)).containsExactly("TICKET_ASSIGNED");
    }

    private List<String> history(long id) {
        return db.queryForList("SELECT transition_action FROM dbo.ticket_status_history WHERE ticket_id=? ORDER BY id",
                String.class, id);
    }

    private List<String> audits(long id) {
        return db.queryForList("""
                SELECT JSON_VALUE(payload_json,'$.action') FROM dbo.ticket_audit_outbox
                WHERE aggregate_id=? ORDER BY event_sequence
                """, String.class, id);
    }

    @Test
    void auditFollowsCommittedWorkflowWithoutCopyingFreeText() {
        long id = submissions.create(actor(2), request(List.of()), List.of()).id();
        technician(tech + 1);
        var review = workflow.review(actor(3), id, new ReviewTicketRequest(0L));
        var first = workflow.assign(actor(3), id, new AssignTicketRequest(review.version(), tech + 1));
        var change = workflow.reassign(actor(3), id,
                new ReassignTicketRequest(first.version(), tech, "private shift reason"));
        var started = workflow.start(actor(tech), id, new StartTicketRequest(change.version()));
        workflow.addWorkLog(actor(tech), id, new AddWorkLogRequest(started.version(), WorkLogType.REPAIR,
                "private work log", OffsetDateTime.parse("2026-10-01T11:00:00Z"), null, 5));
        var resolved = workflow.resolve(actor(tech), id,
                new ResolveTicketRequest(started.version() + 1, ResolutionOutcome.FIXED, "private repair"));
        workflow.close(actor(2), id, new CloseTicketRequest(resolved.version(), "private close"));
        assertThat(audits(id)).containsExactly("SUBMIT", "BEGIN_REVIEW", "ASSIGN", "REASSIGN",
                "START_WORK", "ADD_WORK_LOG", "RESOLVE", "CLOSE");
        assertThat(events(id)).containsExactly("TICKET_ASSIGNED", "TICKET_RESOLVED");
        assertThat(db.queryForList("""
                SELECT CAST(JSON_VALUE(payload_json,'$.actorId') AS bigint) FROM dbo.ticket_audit_outbox
                WHERE aggregate_id=? ORDER BY event_sequence
                """, Long.class, id)).containsExactly(2L, 3L, 3L, 3L, tech, tech, tech, 2L);
        assertThat(db.queryForList("SELECT payload_json FROM dbo.ticket_audit_outbox WHERE aggregate_id=?",
                String.class, id)).allSatisfy(body -> assertThat(body)
                .doesNotContain("private", "Router", "Offline", "storageKey", "token", "reason"));
        assertThat(db.queryForObject("""
                SELECT CONCAT(JSON_VALUE(payload_json,'$.before.technicianId'), ':',
                              JSON_VALUE(payload_json,'$.after.technicianId'))
                FROM dbo.ticket_audit_outbox WHERE aggregate_id=? AND JSON_VALUE(payload_json,'$.action')='REASSIGN'
                """, String.class, id)).isEqualTo((tech + 1) + ":" + tech);
    }

    @Test
    void auditFailureRollsBackAssignmentAndNotificationTogether() {
        long id = reviewed();
        db.execute("ALTER TABLE dbo.ticket_audit_outbox ADD CONSTRAINT reject_audit CHECK (aggregate_id <> " + id + ")");
        try {
            assertThatThrownBy(() -> assign(id, tech)).isInstanceOf(DataIntegrityViolationException.class)
                    .hasStackTraceContaining("reject_audit");
        } finally {
            db.execute("ALTER TABLE dbo.ticket_audit_outbox DROP CONSTRAINT reject_audit");
        }
        state(id, "UNDER_REVIEW", 0);
        assertThat(history(id)).isEmpty();
        assertThat(events(id)).isEmpty();
        assertThat(audits(id)).isEmpty();
        assign(id, tech);
        assignedOnce(id);
    }

    private List<String> events(long id) {
        return db.queryForList("SELECT event_type FROM dbo.ticket_outbox WHERE aggregate_id=? ORDER BY event_type",
                String.class, id);
    }

    @Test
    void sameVersionAllowsOnlyOneAssignment() {
        long id = reviewed();
        technician(tech + 1);
        assertThatThrownBy(() -> race.run((tx, waiting) -> {
            assign(id, tech);
            waiting.run();
        }, () -> assign(id, tech + 1))).isInstanceOf(StaleWriteException.class);
        assignedOnce(id);
    }

    @Test
    void lastSlotIsSerializedBeforeTheFirstAssignmentIsInserted() {
        long first = reviewed();
        long second = reviewed();
        assertThatThrownBy(() -> race.run((tx, waiting) -> {
            // Catalog is called after the capacity check but before inserting any assignment.
            when(catalog.locationAncestry(1L)).thenAnswer(call -> {
                waiting.run();
                return List.of(ROOM);
            }).thenReturn(List.of(ROOM));
            assign(first, tech);
        }, () -> assign(second, tech))).isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("CAPACITY_REACHED");
        assignedOnce(first);
        state(second, "UNDER_REVIEW", 0);
        assertThat(history(second)).isEmpty();
        assertThat(events(second)).isEmpty();
        assertThat(db.queryForList("""
                SELECT ticket_id FROM dbo.ticket_assignments WHERE technician_id=? AND ended_at IS NULL
                """, Long.class, tech)).containsExactly(first);
    }

    @Test
    void competingWorkLogsIncrementVersionOnlyOnce() {
        long id = reviewed();
        assign(id, tech);
        workflow.start(actor(tech), id, new StartTicketRequest(1L));
        assertThatThrownBy(() -> race.run((tx, waiting) -> {
            log(id, "First");
            waiting.run();
        }, () -> log(id, "Second"))).isInstanceOf(StaleWriteException.class);
        state(id, "IN_PROGRESS", 3);
        assertThat(db.queryForList("SELECT work_description FROM dbo.work_logs WHERE ticket_id=?", String.class, id))
                .containsExactly("First");
        assertThat(history(id)).containsExactly("ASSIGN", "START_WORK");
        assertThat(events(id)).containsExactly("TICKET_ASSIGNED");
    }

    private long draft() {
        long skill = db.queryForObject("INSERT dbo.skills(code,name) OUTPUT INSERTED.id VALUES (?,'Repair')",
                Long.class, "SKILL-" + category);
        long sla = db.queryForObject("""
                INSERT dbo.sla_policies(policy_name,priority,resolution_minutes)
                OUTPUT INSERTED.id VALUES (?,'NORMAL',60)
                """, Long.class, "Policy-" + category);
        return db.queryForObject("""
                INSERT dbo.category_form_versions(category_id,version_number,default_skill_id,default_sla_policy_id)
                OUTPUT INSERTED.id VALUES (?,2,?,?)
                """, Long.class, category, skill, sla);
    }

    private CreateTicketRequest request(List<CreateTicketRequest.Attachment> attachments) {
        return new CreateTicketRequest(category, form, 1L, null, "Router", "Offline",
                List.of(new CreateTicketRequest.DynamicValue("device", TextNode.valueOf("Router"))), attachments);
    }

    private void publishedOnly(long draft) {
        assertThat(db.queryForList("""
                SELECT id FROM dbo.category_form_versions WHERE category_id=? AND form_status='PUBLISHED'
                """, Long.class, category)).containsExactly(draft);
        assertThat(db.queryForObject("SELECT form_status FROM dbo.category_form_versions WHERE id=?",
                String.class, form)).isEqualTo("ARCHIVED");
    }

    @Test
    void publishingFirstRejectsTheWaitingSubmissionAsStale() {
        long draft = draft();
        assertThatThrownBy(() -> race.run((tx, waiting) -> {
            categories.publish(draft, 0, 3L);
            waiting.run();
        }, () -> submissions.create(actor(2), request(List.of()), List.of())))
                .isInstanceOfSatisfying(TicketSubmissionException.class, failure -> {
                    assertThat(failure.getStatus().value()).isEqualTo(409);
                    assertThat(failure.getType().getPath()).endsWith("/form-version-changed");
                });
        publishedOnly(draft);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM dbo.tickets WHERE category_id=?", Integer.class, category))
                .isZero();
    }

    @Test
    void submittingFirstKeepsTheOriginalFormAndAnswersAfterPublication() throws Exception {
        long draft = draft();
        race.run((tx, waiting) -> {
            when(catalog.validateTicket(1L, null)).thenAnswer(call -> {
                waiting.run();
                return new CatalogClient.TicketReferences(ROOM, null);
            });
            submissions.create(actor(2), request(List.of()), List.of());
        }, () -> categories.publish(draft, 0, 3L));
        publishedOnly(draft);
        long id = db.queryForObject("SELECT id FROM dbo.tickets WHERE category_id=? AND form_version_id=?",
                Long.class, category, form);
        state(id, "SUBMITTED", 0);
        assertThat(history(id)).containsExactly("SUBMIT");
        assertThat(db.queryForList("""
                SELECT value_json FROM dbo.ticket_field_values WHERE ticket_id=? AND form_version_id=?
                """, String.class, id, form)).containsExactly("\"Router\"");
    }

    @Test
    void waitingAssignmentCanUseOriginalVersionWhenFirstTransactionRollsBack() throws Exception {
        long id = reviewed();
        technician(tech + 1);
        race.run((tx, waiting) -> {
            assign(id, tech + 1);
            assertThat(events(id)).containsExactly("TICKET_ASSIGNED");
            waiting.run();
            tx.setRollbackOnly();
        }, () -> assign(id, tech));

        assignedOnce(id);
        assertThat(db.queryForObject("""
                SELECT JSON_VALUE(payload_json,'$.technicianId') FROM dbo.ticket_outbox WHERE aggregate_id=?
                """, Long.class, id)).isEqualTo(tech);
    }

    @Test
    void rejectingOutboxInsertRollsBackAssignmentAndAllowsRetry() {
        long id = reviewed();
        db.execute("ALTER TABLE dbo.ticket_outbox ADD CONSTRAINT reject_test_event CHECK (aggregate_id <> " + id + ")");
        try {
            assertThatThrownBy(() -> assign(id, tech))
                    .isInstanceOf(DataIntegrityViolationException.class).hasStackTraceContaining("reject_test_event");
        } finally {
            db.execute("ALTER TABLE dbo.ticket_outbox DROP CONSTRAINT reject_test_event");
        }
        state(id, "UNDER_REVIEW", 0);
        assertThat(history(id)).isEmpty();
        assertThat(events(id)).isEmpty();
        assertThat(db.queryForObject("SELECT COUNT(*) FROM dbo.ticket_assignments WHERE ticket_id=?", Integer.class, id))
                .isZero();
        assign(id, tech);
        assignedOnce(id);
    }

    @Test
    void identityOutageAfterStartFlushRestoresAssignmentAndHistory() {
        long id = reviewed();
        assign(id, tech);
        when(identity.get(3)).thenThrow(new IdentityClient.IdentityUnavailableException(null));
        assertThatThrownBy(() -> workflow.start(actor(tech), id, new StartTicketRequest(1L)))
                .isInstanceOf(IdentityClient.IdentityUnavailableException.class);
        assignedOnce(id);
        assertThat(db.queryForMap("SELECT accepted_at,ended_at FROM dbo.ticket_assignments WHERE ticket_id=?", id))
                .containsEntry("accepted_at", null).containsEntry("ended_at", null);
    }

    @Test
    void failedReplacementRestoresTheAlreadyFlushedPreviousAssignment() {
        long id = reviewed();
        assign(id, tech);
        long replacement = tech + 1;
        technician(replacement);
        db.execute("ALTER TABLE dbo.ticket_assignments ADD CONSTRAINT reject_test_replacement "
                + "CHECK (technician_id <> " + replacement + ")");
        try {
            assertThatThrownBy(() -> workflow.reassign(actor(3), id,
                    new ReassignTicketRequest(1L, replacement, "Change shift")))
                    .isInstanceOf(DataIntegrityViolationException.class).hasStackTraceContaining("reject_test_replacement");
        } finally {
            db.execute("ALTER TABLE dbo.ticket_assignments DROP CONSTRAINT reject_test_replacement");
        }
        assignedOnce(id);
        assertThat(db.queryForMap("SELECT ended_at,end_reason FROM dbo.ticket_assignments WHERE ticket_id=?", id))
                .containsEntry("ended_at", null).containsEntry("end_reason", null);
    }

    @Test
    void failedVersionUpdateRollsBackWorkLogInsert() {
        long id = reviewed();
        assign(id, tech);
        workflow.start(actor(tech), id, new StartTicketRequest(1L));
        db.execute("ALTER TABLE dbo.tickets ADD CONSTRAINT reject_test_version "
                + "CHECK (id <> " + id + " OR version < 3)");
        try {
            assertThatThrownBy(() -> log(id, "Attempt"))
                    .isInstanceOf(DataIntegrityViolationException.class).hasStackTraceContaining("reject_test_version");
        } finally {
            db.execute("ALTER TABLE dbo.tickets DROP CONSTRAINT reject_test_version");
        }
        state(id, "IN_PROGRESS", 2);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM dbo.work_logs WHERE ticket_id=?", Integer.class, id)).isZero();
        log(id, "Retry");
        state(id, "IN_PROGRESS", 3);
    }

    @Test
    void rollingBackResolutionRemovesItsOutboxEventAndRestoresCapacityUsage() {
        long id = reviewed();
        assign(id, tech);
        workflow.start(actor(tech), id, new StartTicketRequest(1L));
        log(id, "Diagnosed");
        var resolution = new ResolveTicketRequest(3L, ResolutionOutcome.FIXED, "Replaced cable");
        transactions.executeWithoutResult(tx -> {
            workflow.resolve(actor(tech), id, resolution);
            state(id, "RESOLVED", 4);
            assertThat(history(id)).containsExactly("ASSIGN", "START_WORK", "RESOLVE");
            assertThat(events(id)).containsExactly("TICKET_ASSIGNED", "TICKET_RESOLVED");
            tx.setRollbackOnly();
        });

        state(id, "IN_PROGRESS", 3);
        assertThat(history(id)).containsExactly("ASSIGN", "START_WORK");
        assertThat(audits(id)).containsExactly("ASSIGN", "START_WORK", "ADD_WORK_LOG");
        assertThat(events(id)).containsExactly("TICKET_ASSIGNED");
        assertThat(db.queryForMap("SELECT resolution_outcome,resolution_summary,resolved_at FROM dbo.tickets WHERE id=?", id))
                .containsEntry("resolution_outcome", null).containsEntry("resolution_summary", null)
                .containsEntry("resolved_at", null);
        long waiting = reviewed();
        assertThatThrownBy(() -> assign(waiting, tech)).isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("CAPACITY_REACHED");
        workflow.resolve(actor(tech), id, resolution);
        assertThat(events(id)).containsExactly("TICKET_ASSIGNED", "TICKET_RESOLVED");
        assign(waiting, tech);
        assignedOnce(waiting);
    }

    @Test
    void rollingBackCreationRemovesTicketAnswersEvidenceAndSubmitHistory() {
        var request = request(List.of(new CreateTicketRequest.Attachment(0, null)));
        byte[] png = {(byte) 0x89, 80, 78, 71, 13, 10, 26, 10};
        var image = new MockMultipartFile("files", "router.png", "image/png", png);
        long id = transactions.execute(tx -> {
            long created = submissions.create(actor(2), request, List.of(image)).id();
            state(created, "SUBMITTED", 0);
            assertThat(history(created)).containsExactly("SUBMIT");
            assertThat(audits(created)).containsExactly("SUBMIT");
            assertThat(db.queryForObject("SELECT COUNT(*) FROM dbo.ticket_field_values WHERE ticket_id=?",
                    Integer.class, created)).isOne();
            String key = db.queryForObject("SELECT storage_key FROM dbo.ticket_attachments WHERE ticket_id=?",
                    String.class, created);
            assertThat(root.resolve(key)).hasBinaryContent(png);
            tx.setRollbackOnly();
            return created;
        });

        assertThat(audits(id)).isEmpty();
        assertThat(db.queryForObject("SELECT COUNT(*) FROM dbo.tickets WHERE id=?", Integer.class, id)).isZero();
        assertThat(db.queryForObject("SELECT COUNT(*) FROM dbo.ticket_field_values WHERE ticket_id=?", Integer.class, id))
                .isZero();
        assertThat(db.queryForObject("SELECT COUNT(*) FROM dbo.ticket_attachments WHERE ticket_id=?", Integer.class, id))
                .isZero();
        assertThat(history(id)).isEmpty();
        assertThat(root).isEmptyDirectory();
    }
}
