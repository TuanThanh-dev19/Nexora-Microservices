package com.nexora.report.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.MSSQLServerContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.nexora.catalog.CatalogClient.AssetReference;
import com.nexora.catalog.CatalogClient.LocationReference;
import com.nexora.catalog.CatalogClient.ReferenceBatch;
import com.nexora.catalog.CatalogClient;
import com.nexora.common.domain.Priority;
import com.nexora.common.exception.BusinessRuleException;
import com.nexora.identity.IdentityClient.UserIdentity;
import com.nexora.identity.IdentityClient;
import com.nexora.report.dto.TicketReportFilter;
import com.nexora.report.dto.TicketReportQuery;
import com.nexora.support.SqlOnlyTest;
import com.nexora.ticket.dto.response.TicketSummaryResponse;
import com.nexora.ticket.entity.TicketStatus;

@SpringBootTest
@SqlOnlyTest
@Testcontainers
@Transactional
@EnabledIfEnvironmentVariable(named = "RUN_SQLSERVER_IT", matches = "(?i)true")
class TicketReportSqlServerIntegrationTest {
    private static final OffsetDateTime NOW = OffsetDateTime.parse("2026-10-15T10:30:00+07:00");
    private static final OffsetDateTime START = OffsetDateTime.parse("2026-10-15T00:00:00+07:00");
    private static final LocalDate DAY = START.toLocalDate();
    private static final TicketReportFilter FILTER = new TicketReportFilter(DAY, DAY, 3L, Priority.HIGH);
    private static final LocationReference ROOM = new LocationReference(3L, "R", "Room", "ROOM", null, true);
    private static final AssetReference ASSET = new AssetReference(8L, "PC-8", "ACTIVE", 3L, 1L, 0L);
    private static final UserIdentity USER = new UserIdentity(2L, null, "Reporter", "ACTIVE", List.of(), 0L);

    @Container
    static final MSSQLServerContainer<?> SQL = new MSSQLServerContainer<>(
            "mcr.microsoft.com/mssql/server:2022-CU26-ubuntu-22.04").acceptLicense();
    @TempDir static Path root;

    @TestConfiguration
    static class TimeConfig {
        @Bean
        @Primary
        Clock testClock() {
            return Clock.fixed(NOW.toInstant(), ZoneId.of("America/Los_Angeles"));
        }
    }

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
    @Autowired TicketReportService reports;
    @MockitoBean CatalogClient catalog;
    @MockitoBean IdentityClient identity;
    private long categoryId;
    private long formId;

    @BeforeEach
    void seedCategory() {
        categoryId = db.queryForObject("""
                INSERT dbo.incident_categories(code,name) OUTPUT INSERTED.id VALUES ('IT','IT')
                """, Long.class);
        formId = db.queryForObject("""
                INSERT dbo.category_form_versions(category_id,version_number,form_status,published_at)
                OUTPUT INSERTED.id VALUES (?,1,'PUBLISHED',SYSUTCDATETIME())
                """, Long.class, categoryId);
    }

    private void ticket(String number, String status, OffsetDateTime created, OffsetDateTime due) {
        db.update("""
                INSERT dbo.tickets(ticket_number,reporter_id,category_id,form_version_id,location_id,asset_id,
                    title,description,priority,ticket_status,created_at,sla_due_at)
                VALUES (?,2,?,?,3,8,'Network','Router','HIGH',?,?,?)
                """, number, categoryId, formId, status, created, due);
    }

    private void stubPage() {
        when(catalog.resolveBatch(List.of(3L), List.of(8L)))
                .thenReturn(new ReferenceBatch(List.of(ROOM), List.of(ASSET)));
        when(identity.resolveBatch(List.of(2L))).thenReturn(List.of(USER));
    }

    @Test
    void aggregatesAllMatchesButResolvesOnlyTheRequestedPageInStableOrder() {
        ticket("FIRST", "REOPENED", NOW, NOW.minusSeconds(1));
        ticket("SECOND", "ASSIGNED", NOW, NOW);
        ticket("MIDNIGHT", "CLOSED", START, NOW.minusHours(1));
        ticket("LAST", "SUBMITTED", START.plusDays(1).minusSeconds(1), null);
        ticket("BEFORE", "SUBMITTED", START.minusSeconds(1), null);
        ticket("AFTER", "SUBMITTED", START.plusDays(1), null);
        ticket("OTHER", "SUBMITTED", NOW, null);
        ticket("LOW", "SUBMITTED", NOW, null);
        db.update("UPDATE dbo.tickets SET location_id=7 WHERE ticket_number='OTHER'");
        db.update("UPDATE dbo.tickets SET priority='LOW' WHERE ticket_number='LOW'");
        stubPage();

        var result = reports.getReport(new TicketReportQuery(FILTER, PageRequest.of(0, 2)));
        assertThat(result.summary().generatedAt()).isEqualTo(NOW);
        assertThat(result.summary().timeZone()).isEqualTo("Asia/Bangkok");
        assertThat(result.summary().totalTickets()).isEqualTo(4);
        assertThat(result.summary().overdueTickets()).isOne();
        assertThat(result.summary().statusCounts()).containsOnlyKeys(TicketStatus.values())
                .containsEntry(TicketStatus.CLOSED, 1L).containsEntry(TicketStatus.SUBMITTED, 1L)
                .containsEntry(TicketStatus.REJECTED, 0L);
        assertThat(result.tickets().totalPages()).isEqualTo(2);
        assertThat(result.tickets().content()).extracting(TicketSummaryResponse::ticketNumber)
                .containsExactly("LAST", "FIRST");
        assertThat(result.tickets().content().getFirst().asset().assetCode()).isEqualTo("PC-8");
        verify(catalog).resolveBatch(List.of(3L), List.of(8L));
        verify(identity).resolveBatch(List.of(2L));

        var second = reports.getReport(new TicketReportQuery(FILTER, PageRequest.of(1, 2)));
        assertThat(second.tickets().content()).extracting(TicketSummaryResponse::ticketNumber)
                .containsExactly("SECOND", "MIDNIGHT");
        assertThat(second.summary()).isEqualTo(result.summary());
    }

    @Test
    void countsOverdueOnlyForActiveStatusesAndStrictlyPastDueDates() {
        for (TicketStatus status : TicketStatus.values()) {
            ticket(status.name(), status.name(), NOW, NOW.minusSeconds(1));
        }
        ticket("FUTURE", "ASSIGNED", NOW, NOW.plusSeconds(1));
        ticket("NO-SLA", "IN_PROGRESS", NOW, null);
        ticket("DUE", "ASSIGNED", NOW, NOW);
        var result = reports.getReport(new TicketReportQuery(FILTER, PageRequest.of(Integer.MAX_VALUE, 100)));
        assertThat(result.summary().overdueTickets()).isEqualTo(5);
        assertThat(result.summary().totalTickets()).isEqualTo(12);
        assertThat(result.tickets().content()).isEmpty();
        assertThat(result.tickets().totalPages()).isOne();
        verifyNoInteractions(identity, catalog);
    }

    @Test
    void emptyReportAndHeaderOnlyExportSkipRemoteLookups() {
        var result = reports.getReport(new TicketReportQuery(FILTER, PageRequest.of(0, 20)));
        assertThat(result.summary().statusCounts().values()).containsOnly(0L);
        assertThat(result.summary().totalTickets()).isZero();
        assertThat(result.summary().overdueTickets()).isZero();
        assertThat(result.tickets().totalPages()).isZero();
        assertThat(new String(reports.exportReport(FILTER).content(), StandardCharsets.UTF_8).lines().count()).isOne();
        verifyNoInteractions(identity, catalog);
    }

    @Test
    void exportsAllMatchingTicketsInOrderWithoutResolvingAssets() {
        ticket("OLD", "CLOSED", START, null);
        ticket("NEW", "SUBMITTED", NOW, null);
        ticket("OUTSIDE", "SUBMITTED", START.plusDays(1), null);
        ticket("LOW", "SUBMITTED", NOW, null);
        db.update("UPDATE dbo.tickets SET priority='LOW' WHERE ticket_number='LOW'");
        when(catalog.locations(List.of(3L))).thenReturn(List.of(ROOM));
        when(identity.resolveBatch(List.of(2L))).thenReturn(List.of(USER));
        var result = reports.exportReport(FILTER);
        assertThat(result.filename()).isEqualTo("ticket-report_2026-10-15_to_2026-10-15_20261015-103000_ICT.csv");
        assertThat(new String(result.content(), StandardCharsets.UTF_8))
                .startsWith("\uFEFF").containsSubsequence("NEW,Network", "Room,IT,Reporter", "OLD,Network")
                .doesNotContain("OUTSIDE", "LOW", "PC-8");
        verify(catalog).locations(List.of(3L));
        verify(identity).resolveBatch(List.of(2L));
    }

    @Test
    void permitsTenThousandButRejectsOneExtraRowBeforeResolvingReferences() {
        db.update("""
                INSERT dbo.tickets(ticket_number,reporter_id,category_id,form_version_id,location_id,
                    title,description,priority,created_at)
                SELECT CONCAT('T-',value),2,?,?,3,'Network','Router','HIGH',?
                FROM GENERATE_SERIES(1,10001)
                """, categoryId, formId, NOW);
        assertThatThrownBy(() -> reports.exportReport(FILTER)).isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("10001");
        verifyNoInteractions(identity, catalog);
        db.update("DELETE FROM dbo.tickets WHERE ticket_number='T-10001'");
        when(catalog.locations(List.of(3L))).thenReturn(List.of(ROOM));
        when(identity.resolveBatch(List.of(2L))).thenReturn(List.of(USER));
        var csv = new String(reports.exportReport(FILTER).content(), StandardCharsets.UTF_8);
        assertThat(csv.lines().count()).isEqualTo(10001);
    }
}
