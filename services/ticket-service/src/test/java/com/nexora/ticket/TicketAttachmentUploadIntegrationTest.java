package com.nexora.ticket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockPart;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;
import org.testcontainers.containers.MSSQLServerContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexora.common.storage.FileStorageException;
import com.nexora.common.storage.FileStorageService;
import com.nexora.identity.IdentityClient;
import com.nexora.identity.IdentityClient.UserIdentity;
import com.nexora.support.SqlOnlyTest;

@SpringBootTest
@SqlOnlyTest
@AutoConfigureMockMvc
@Testcontainers
@EnabledIfEnvironmentVariable(named = "RUN_SQLSERVER_IT", matches = "(?i)true")
class TicketAttachmentUploadIntegrationTest {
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

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate db;
    @Autowired ObjectMapper json;
    @MockitoBean IdentityClient identity;
    @MockitoSpyBean FileStorageService storage;

    private static final String PATH = "/api/v1/tickets/{id}/attachments";
    private static final String METADATA = "{\"attachmentType\":\"WORK_RESULT\"}";
    private static final byte[] PNG = {(byte) 0x89, 80, 78, 71, 13, 10, 26, 10};
    private static final byte[] JPEG = {(byte) 0xff, (byte) 0xd8, (byte) 0xff, (byte) 0xd9};
    private long ticketId;

    @BeforeEach
    void setup() {
        if (db.queryForObject("SELECT COUNT(*) FROM dbo.incident_categories", Integer.class) == 0) {
            db.update("INSERT dbo.incident_categories(code,name) VALUES ('IT','IT')");
            db.update("""
                    INSERT dbo.category_form_versions(category_id,version_number,form_status,published_at)
                    VALUES (1,1,'PUBLISHED',SYSUTCDATETIME())
                    """);
            db.update("INSERT dbo.technician_profiles(technician_id) VALUES (5),(6)");
            // Force the second INSERT to fail after the files have been written.
            db.execute("ALTER TABLE dbo.ticket_attachments ADD CHECK (original_name <> 'reject.png')");
        }
        ticketId = db.queryForObject("""
                INSERT dbo.tickets(ticket_number,reporter_id,category_id,form_version_id,location_id,
                    title,description,ticket_status,version)
                OUTPUT INSERTED.id
                VALUES (?,2,1,1,1,'Network','Router','IN_PROGRESS',7)
                """, Long.class, "NX-" + UUID.randomUUID().toString().substring(0, 18));
        db.update("INSERT dbo.ticket_assignments(ticket_id,technician_id,assigned_by) VALUES (?,5,3)", ticketId);
        when(identity.get(5)).thenReturn(user(5, "TECHNICIAN"));
        when(identity.get(2)).thenReturn(user(2, "REQUESTER"));
        when(identity.get(3)).thenReturn(user(3, "MANAGER"));
        when(identity.get(6)).thenReturn(user(6, "TECHNICIAN"));
    }

    private static UserIdentity user(long id, String role) {
        return new UserIdentity(id, id + "@example.test", "User " + id, "ACTIVE", List.of(role), 1L);
    }

    private static MockPart image(String name) {
        boolean png = name.endsWith(".png");
        return new MockPart("files", name, png ? PNG : JPEG, png ? MediaType.IMAGE_PNG : MediaType.IMAGE_JPEG);
    }

    private MockMultipartHttpServletRequestBuilder request(String metadata, MockPart... files) {
        var request = multipart(PATH, ticketId).part(new MockPart("metadata", metadata.getBytes(StandardCharsets.UTF_8)));
        for (var file : files) request.part(file);
        return request;
    }

    private ResultActions upload(long actor, MockPart... files) throws Exception {
        return mvc.perform(request(METADATA, files).with(jwt().jwt(j -> j.subject(Long.toString(actor)))));
    }

    private List<String> auditRows() {
        return db.queryForList("SELECT payload_json FROM dbo.ticket_audit_outbox WHERE aggregate_id=?",
                String.class, ticketId);
    }

    @Test
    void rejectedAuditRemovesUploadedFilesAndAttachmentRows() throws Exception {
        var previous = disk();
        db.execute("ALTER TABLE dbo.ticket_audit_outbox ADD CONSTRAINT reject_upload_audit CHECK (aggregate_id <> "
                + ticketId + ")");
        try {
            upload(5, image("first.png"), image("second.png")).andExpect(status().isInternalServerError());
        } finally {
            db.execute("ALTER TABLE dbo.ticket_audit_outbox DROP CONSTRAINT reject_upload_audit");
        }
        assertThat(disk()).isEqualTo(previous);
        assertThat(keys()).isEmpty();
        assertThat(auditRows()).isEmpty();
    }

    private List<String> keys() {
        return db.queryForList("SELECT storage_key FROM dbo.ticket_attachments WHERE ticket_id=? ORDER BY id",
                String.class, ticketId);
    }

    private List<Path> disk() throws Exception {
        try (var files = Files.list(root)) {
            return files.sorted().toList();
        }
    }

    @Test
    void storesFiveFilesInOrderAndServesBytesWithoutChangingTicket() throws Exception {
        var names = List.of("a.png", "b.jpg", "c.png", "d.jpg", "e.png");
        var result = upload(5, names.stream().map(TicketAttachmentUploadIntegrationTest::image).toArray(MockPart[]::new))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$[0].uploadedBy.id").value(5))
                .andExpect(jsonPath("$[0].uploadedBy.fullName").value("User 5"))
                .andExpect(jsonPath("$[0].attachmentType").value("WORK_RESULT"))
                .andExpect(jsonPath("$[0].storageKey").doesNotExist())
                .andReturn();
        var rows = json.readTree(result.getResponse().getContentAsByteArray());
        assertThat(rows).hasSize(5);
        assertThat(keys()).hasSize(5);
        for (int i = 0; i < rows.size(); i++) {
            var row = rows.get(i);
            assertThat(row.size()).isEqualTo(8);
            assertThat(row.path("originalName").asText()).isEqualTo(names.get(i));
            mvc.perform(get(PATH + "/{file}/content", ticketId, row.path("id").asLong())
                            .with(jwt().jwt(j -> j.subject("2"))))
                    .andExpect(status().isOk()).andExpect(content().bytes(i % 2 == 0 ? PNG : JPEG));
        }
        assertThat(auditRows()).singleElement().satisfies(payload -> assertThat(payload)
                .contains("UPLOAD_WORK_RESULT", "attachmentIds").doesNotContain(".png", ".jpg", "storageKey"));
        assertThat(db.queryForObject("""
                SELECT COUNT(*) FROM dbo.ticket_audit_outbox o
                CROSS APPLY OPENJSON(o.payload_json,'$.after.attachmentIds') a
                JOIN dbo.ticket_attachments t ON t.ticket_id=o.aggregate_id AND t.id=CAST(a.value AS bigint)
                WHERE o.aggregate_id=?
                """, Integer.class, ticketId)).isEqualTo(5);
        assertThat(db.queryForMap("SELECT version, ticket_status FROM dbo.tickets WHERE id=?", ticketId))
                .containsEntry("version", 7L).containsEntry("ticket_status", "IN_PROGRESS");
    }

    @Test
    void checksFreshIdentityVisibilityAssignmentAndStateBeforeStorage() throws Exception {
        mvc.perform(request(METADATA, image("a.png"))).andExpect(status().isUnauthorized());
        upload(2, image("a.png")).andExpect(status().isForbidden());
        upload(3, image("a.png")).andExpect(status().isForbidden());
        upload(6, image("a.png")).andExpect(status().isNotFound());
        db.update("UPDATE dbo.tickets SET ticket_status='ASSIGNED' WHERE id=?", ticketId);
        upload(5, image("a.png")).andExpect(status().isUnprocessableEntity());
        db.update("UPDATE dbo.ticket_assignments SET ended_at=SYSUTCDATETIME() WHERE ticket_id=?", ticketId);
        upload(5, image("a.png")).andExpect(status().isForbidden());
        when(identity.get(5)).thenReturn(user(6, "TECHNICIAN"));
        upload(5, image("a.png")).andExpect(status().isUnauthorized());
        when(identity.get(5)).thenReturn(new UserIdentity(5L, null, null, "DISABLED", List.of("TECHNICIAN"), 2L));
        upload(5, image("a.png")).andExpect(status().isUnauthorized());
        when(identity.get(5)).thenThrow(new IdentityClient.IdentityUnavailableException(null));
        upload(5, image("a.png")).andExpect(status().isServiceUnavailable());
        assertThat(auditRows()).isEmpty();
        verifyNoInteractions(storage);
    }

    @Test
    void rejectsBadMetadataAndValidatesTheWholeBatchBeforeWriting() throws Exception {
        mvc.perform(request("{\"attachmentType\":\"WORK_RESULT\",\"uploadedBy\":5}", image("a.png"))
                        .with(jwt().jwt(j -> j.subject("5"))))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.fieldErrors.metadata").exists());
        var file = image("a.png");
        upload(5).andExpect(status().isBadRequest());
        upload(5, file, file, file, file, file, file).andExpect(status().isBadRequest());
        upload(5, file, new MockPart("files", "fake.png", JPEG, MediaType.IMAGE_PNG))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.fieldErrors.files").exists());
        upload(5, new MockPart("files", "fake.gif", PNG, MediaType.IMAGE_GIF))
                .andExpect(status().isUnsupportedMediaType());
        upload(5, new MockPart("files", "large.png", new byte[5242881], MediaType.IMAGE_PNG))
                .andExpect(status().isPayloadTooLarge());
        verifyNoInteractions(storage);
        assertThat(keys()).isEmpty();
    }

    @Test
    void rollsBackFilesAndRowsOnSqlOrStorageFailureAndKeepsPreviousBatch() throws Exception {
        upload(5, image("original.png")).andExpect(status().isCreated());
        var originalKeys = keys();
        var originalFiles = disk();
        upload(5, image("first.png"), image("reject.png")).andExpect(status().isInternalServerError())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
        assertThat(keys()).isEqualTo(originalKeys);
        assertThat(disk()).isEqualTo(originalFiles);

        doThrow(new FileStorageException("Simulated disk failure", null)).when(storage)
                .store(argThat(file -> "fail.jpg".equals(file.getOriginalFilename())));
        upload(5, image("second.png"), image("fail.jpg")).andExpect(status().isInternalServerError());
        assertThat(auditRows()).hasSize(1);
        assertThat(keys()).isEqualTo(originalKeys);
        assertThat(disk()).isEqualTo(originalFiles);
    }

    @Test
    void competingWorkflowCannotTakeTheTicketLockDuringStorage() throws Exception {
        // Write to the ticket row itself so SQL Server cannot serve the probe from a covering index.
        var conflict = new AtomicReference<SQLException>();
        try (var connection = db.getDataSource().getConnection();
                var statement = connection.prepareStatement(
                        "UPDATE dbo.tickets WITH (ROWLOCK, NOWAIT) SET ticket_status='RESOLVED' WHERE id=?")) {
            connection.setAutoCommit(false);
            statement.setLong(1, ticketId);
            doAnswer(call -> {
                try {
                    statement.executeUpdate();
                } catch (SQLException ex) {
                    conflict.set(ex);
                } finally {
                    connection.rollback();
                }
                return call.callRealMethod();
            }).when(storage).store(any());
            upload(5, image("result.png")).andExpect(status().isCreated());
            SQLException error = conflict.get();
            assertThat((Throwable) error).as("competing update must hit a lock timeout").isNotNull();
            assertThat(error.getErrorCode()).as(error.getMessage()).isEqualTo(1222);
            assertThat(statement.executeUpdate()).isOne();
            connection.rollback();
        }
        assertThat(keys()).hasSize(1);
    }
}
