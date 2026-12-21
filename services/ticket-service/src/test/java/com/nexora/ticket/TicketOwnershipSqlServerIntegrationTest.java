package com.nexora.ticket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.MSSQLServerContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.nexora.catalog.CatalogClient;
import com.nexora.identity.IdentityClient;
import com.nexora.identity.IdentityClient.UserIdentity;
import com.nexora.support.SqlOnlyTest;

@SpringBootTest
@AutoConfigureMockMvc
@SqlOnlyTest
@Testcontainers
@Transactional
@EnabledIfEnvironmentVariable(named = "RUN_SQLSERVER_IT", matches = "(?i)true")
class TicketOwnershipSqlServerIntegrationTest {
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
    @MockitoBean IdentityClient identity;
    @MockitoBean CatalogClient catalog;

    private static final String TICKETS = "/api/v1/tickets";
    private static final String MINE = "/api/v1/technicians/me/assigned-tickets";
    private static final String CONTENT = TICKETS + "/{id}/attachments/{file}/content";
    private static final long ADMIN = 1, ALICE = 2, MANAGER = 3, BOB = 4, CURRENT = 5, FORMER = 6, OTHER = 7;
    private static final byte[] PNG = {(byte) 0x89, 80, 78, 71, 13, 10, 26, 10};
    private long form;
    private long category;
    private long aliceTicket;
    private long bobTicket;
    private long attachment;

    private static UserIdentity user(long id, String... roles) {
        return new UserIdentity(id, id + "@example.test", "User " + id, "ACTIVE", List.of(roles), 1L);
    }

    private static RequestPostProcessor as(long id) {
        // Deliberately stale role claim. Only the role returned by Identity may authorize the request.
        return jwt().jwt(token -> token.subject(Long.toString(id)).claim("roles", List.of("ADMIN")));
    }

    @BeforeEach
    void setup() throws Exception {
        var users = Map.of(ADMIN, user(ADMIN, "ADMIN"), MANAGER, user(MANAGER, "MANAGER"),
                ALICE, user(ALICE, "REQUESTER"), BOB, user(BOB, "REQUESTER"),
                CURRENT, user(CURRENT, "TECHNICIAN"), FORMER, user(FORMER, "TECHNICIAN"),
                OTHER, user(OTHER, "TECHNICIAN"));
        users.forEach((id, user) -> when(identity.get(id)).thenReturn(user));
        when(identity.resolveBatch(anyList())).thenAnswer(call ->
                call.<List<Long>>getArgument(0).stream().map(users::get).toList());
        var room = new CatalogClient.LocationReference(1L, "R1", "Room", "ROOM", null, true);
        when(catalog.resolveBatch(List.of(1L), List.of()))
                .thenReturn(new CatalogClient.ReferenceBatch(List.of(room), List.of()));

        category = db.queryForObject("INSERT dbo.incident_categories(code,name) OUTPUT INSERTED.id VALUES ('IT','IT')",
                Long.class);
        form = db.queryForObject("""
                INSERT dbo.category_form_versions(category_id,version_number,form_status,published_at)
                OUTPUT INSERTED.id VALUES (?,1,'PUBLISHED',SYSUTCDATETIME())
                """, Long.class, category);
        db.update("INSERT dbo.technician_profiles(technician_id) VALUES (?),(?),(?)", CURRENT, FORMER, OTHER);
        aliceTicket = ticket(ALICE, "NX-ALICE", "IN_PROGRESS");
        bobTicket = ticket(BOB, "NX-BOB", "IN_PROGRESS");
        db.update("""
                INSERT dbo.ticket_assignments(ticket_id,technician_id,assigned_by,assigned_at,ended_at)
                VALUES (?,?,?,'2026-10-01','2026-10-02'),(?,?,?,'2026-10-03',NULL),(?,?,?,'2026-10-03',NULL)
                """, aliceTicket, FORMER, MANAGER, aliceTicket, CURRENT, MANAGER, bobTicket, OTHER, MANAGER);
        db.update("""
                INSERT dbo.work_logs(ticket_id,technician_id,work_description,started_at)
                VALUES (?,?,'Alice diagnostics','2026-10-04'),(?,?,'Bob diagnostics','2026-10-04')
                """, aliceTicket, CURRENT, bobTicket, OTHER);
        String key = UUID.randomUUID().toString();
        Files.write(root.resolve(key), PNG);
        attachment = db.queryForObject("""
                INSERT dbo.ticket_attachments(ticket_id,form_version_id,uploaded_by,attachment_type,
                    storage_key,original_name,content_type,size_bytes)
                OUTPUT INSERTED.id VALUES (?,?,?,'REPORT_EVIDENCE',?,'alice.png','image/png',?)
                """, Long.class, aliceTicket, form, ALICE, key, PNG.length);
    }

    private long ticket(long reporter, String number, String status) {
        return db.queryForObject("""
                INSERT dbo.tickets(ticket_number,reporter_id,category_id,form_version_id,location_id,
                    title,description,ticket_status,version)
                OUTPUT INSERTED.id VALUES (?,?,?,?,1,?,'Private details',?,7)
                """, Long.class, number, reporter, category, form, number, status);
    }

    private void hidden(ResultActions response, String resource) throws Exception {
        response.andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("https://nexora.app/problems/resource-not-found"))
                .andExpect(jsonPath("$.detail").value("The requested " + resource + " is unavailable."))
                .andExpect(jsonPath("$.ticketNumber").doesNotExist())
                .andExpect(jsonPath("$.version").doesNotExist());
    }

    @ParameterizedTest
    @ValueSource(longs = {ALICE, BOB})
    void listPaginationAndFiltersNeverIncludeTheOtherReporter(long viewer) throws Exception {
        String own = viewer == ALICE ? "NX-ALICE" : "NX-BOB";
        String other = viewer == ALICE ? "NX-BOB" : "NX-ALICE";
        mvc.perform(get(TICKETS).param("size", "1").with(as(viewer)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.totalPages").value(1))
                .andExpect(jsonPath("$.content[0].ticketNumber").value(own));
        mvc.perform(get(TICKETS).param("keyword", other).param("status", "IN_PROGRESS").with(as(viewer)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(0))
                .andExpect(jsonPath("$.content").isEmpty());
        mvc.perform(get(TICKETS).param("reporterId", Long.toString(viewer)).with(as(viewer)))
                .andExpect(status().isBadRequest());
    }

    @ParameterizedTest
    @ValueSource(longs = {ALICE, BOB, CURRENT, OTHER})
    void hiddenTicketAndMissingTicketHaveTheSameReadContract(long viewer) throws Exception {
        long other = viewer == ALICE || viewer == CURRENT ? bobTicket : aliceTicket;
        for (long id : List.of(other, Long.MAX_VALUE)) {
            hidden(mvc.perform(get(TICKETS + "/{id}", id).with(as(viewer))), "ticket");
            hidden(mvc.perform(get(TICKETS + "/{id}/work-logs", id).with(as(viewer))), "ticket");
        }
        verify(identity, never()).resolveBatch(anyList());
        verify(catalog, never()).resolveBatch(anyList(), anyList());
    }

    @ParameterizedTest
    @ValueSource(longs = {ALICE, CURRENT, FORMER, ADMIN, MANAGER})
    void visibleReadersCanSeeTheTicketWorkLogAndItsEvidence(long viewer) throws Exception {
        mvc.perform(get(TICKETS + "/{id}", aliceTicket).with(as(viewer)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.reporter.id").value((int) ALICE))
                .andExpect(jsonPath("$.attachments[0].id").value((int) attachment))
                .andExpect(jsonPath("$.attachments[0].storageKey").doesNotExist());
        mvc.perform(get(TICKETS + "/{id}/work-logs", aliceTicket).with(as(viewer)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].content").value("Alice diagnostics"));
        mvc.perform(get(CONTENT, aliceTicket, attachment).with(as(viewer)))
                .andExpect(status().isOk()).andExpect(content().bytes(PNG));
    }

    @Test
    void attachmentMustMatchBothVisibleTicketAndMetadata() throws Exception {
        hidden(mvc.perform(get(CONTENT, aliceTicket, attachment).with(as(BOB))), "attachment");
        hidden(mvc.perform(get(CONTENT, bobTicket, attachment).with(as(BOB))), "attachment");
        hidden(mvc.perform(get(CONTENT, bobTicket, attachment).with(as(ADMIN))), "attachment");
        hidden(mvc.perform(get(CONTENT, aliceTicket, Long.MAX_VALUE).with(as(ALICE))), "attachment");
    }

    @Test
    void formerTechnicianSeesHistoryButOnlyCurrentWorkAppearsInAssignedList() throws Exception {
        mvc.perform(get(MINE).with(as(FORMER))).andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));
        mvc.perform(get(MINE).with(as(CURRENT))).andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value((int) aliceTicket));
        mvc.perform(get(MINE).with(as(BOB))).andExpect(status().isForbidden());
        when(identity.get(FORMER)).thenReturn(user(FORMER, "REQUESTER", "TECHNICIAN"));
        ticket(FORMER, "NX-MINE", "SUBMITTED");
        mvc.perform(get(TICKETS).with(as(FORMER))).andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.content[*].ticketNumber", containsInAnyOrder("NX-MINE", "NX-ALICE")));
    }
}
