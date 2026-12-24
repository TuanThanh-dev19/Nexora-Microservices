package com.nexora.dashboard;

import static org.assertj.core.api.Assertions.assertThat;
import static com.nexora.user.entity.RoleCode.ADMIN;
import static com.nexora.user.entity.RoleCode.MANAGER;
import static com.nexora.user.entity.RoleCode.REQUESTER;
import static com.nexora.user.entity.RoleCode.TECHNICIAN;

import java.nio.file.Path;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.Set;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.MSSQLServerContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.nexora.dashboard.application.DashboardSummaryService;
import com.nexora.dashboard.application.DashboardViewer;
import com.nexora.dashboard.dto.DashboardSummaryResponse;
import com.nexora.support.SqlOnlyTest;
import com.nexora.user.entity.RoleCode;

@SpringBootTest
@SqlOnlyTest
@Testcontainers
@Transactional
@EnabledIfEnvironmentVariable(named = "RUN_SQLSERVER_IT", matches = "(?i)true")
class DashboardSummarySqlServerIntegrationTest {
    private static final OffsetDateTime NOW = OffsetDateTime.parse("2026-10-15T10:30:00+07:00");
    private static final OffsetDateTime MONDAY = OffsetDateTime.parse("2026-10-12T00:00:00+07:00");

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
    @Autowired DashboardSummaryService dashboard;
    private long categoryId;
    private long formId;
    private int sequence;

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

    private long ticket(long reporter, String status, OffsetDateTime due, OffsetDateTime resolved) {
        return db.queryForObject("""
                INSERT dbo.tickets(ticket_number,reporter_id,category_id,form_version_id,location_id,
                    title,description,ticket_status,sla_due_at,resolved_at)
                OUTPUT INSERTED.id VALUES (?,?,?,?,1,'Network','Router',?,?,?)
                """, Long.class, "NX-DASH-" + ++sequence, reporter, categoryId, formId, status, due, resolved);
    }

    private DashboardSummaryResponse summary(long viewer, RoleCode... roles) {
        return dashboard.getSummary(new DashboardViewer(viewer, Set.of(roles)));
    }

    @Test
    void countsOwnAndAssignedTicketsOnceEvenWithRepeatedAssignments() {
        long shared = ticket(5, "IN_PROGRESS", NOW.minusHours(1), null);
        long former = ticket(2, "ASSIGNED", null, null);
        ticket(5, "SUBMITTED", null, null);
        ticket(2, "UNDER_REVIEW", NOW, null);
        db.update("INSERT dbo.technician_profiles(technician_id) VALUES (5)");
        db.update("""
                INSERT dbo.ticket_assignments(ticket_id,technician_id,assigned_by,assigned_at,ended_at)
                VALUES (?,5,3,'2026-10-10','2026-10-11'),(?,5,3,'2026-10-12',NULL),
                       (?,5,3,'2026-10-01','2026-10-02')
                """, shared, shared, former);
        assertThat(summary(5, REQUESTER)).isEqualTo(new DashboardSummaryResponse(2, 1, 1, 0, NOW));
        assertThat(summary(5, TECHNICIAN)).isEqualTo(new DashboardSummaryResponse(2, 1, 1, 0, NOW));
        assertThat(summary(5, REQUESTER, TECHNICIAN)).isEqualTo(new DashboardSummaryResponse(3, 1, 1, 0, NOW));
        assertThat(summary(3, MANAGER)).isEqualTo(new DashboardSummaryResponse(4, 1, 2, 0, NOW));
        assertThat(summary(1, ADMIN)).isEqualTo(summary(3, MANAGER));
        assertThat(summary(9, REQUESTER)).isEqualTo(new DashboardSummaryResponse(0, 0, 0, 0, NOW));
    }

    @Test
    void slaIncludesOverdueAndExactThresholdOnlyForOpenTickets() {
        ticket(2, "REOPENED", NOW.plusHours(2), null);
        ticket(2, "IN_PROGRESS", NOW.minusDays(2), null);
        ticket(2, "ASSIGNED", NOW.plusHours(2).plusSeconds(1), null);
        ticket(2, "UNDER_REVIEW", null, null);
        ticket(2, "SUBMITTED", null, null);
        ticket(2, "CANCELLED", NOW.minusHours(1), null);
        ticket(2, "REJECTED", NOW.minusHours(1), null);
        ticket(2, "RESOLVED", NOW.minusHours(1), NOW);
        assertThat(summary(2, REQUESTER)).isEqualTo(new DashboardSummaryResponse(5, 1, 2, 1, NOW));
    }

    @Test
    void resolvedCountUsesBangkokMondayAndSurvivesClosing() {
        long first = ticket(2, "RESOLVED", null, MONDAY);
        ticket(2, "CLOSED", null, MONDAY.minusSeconds(1));
        ticket(2, "CLOSED", null, NOW);
        ticket(2, "RESOLVED", null, MONDAY.plusWeeks(1));
        var expected = new DashboardSummaryResponse(0, 0, 0, 2, NOW);
        assertThat(summary(2, REQUESTER)).isEqualTo(expected);
        db.update("UPDATE dbo.tickets SET ticket_status='CLOSED' WHERE id=?", first);
        assertThat(summary(2, REQUESTER)).isEqualTo(expected);
    }
}
