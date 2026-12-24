package com.nexora.report.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.nexora.catalog.CatalogClient;
import com.nexora.config.JwtRoleConverter;
import com.nexora.identity.IdentityClient;
import com.nexora.identity.IdentityClient.UserIdentity;
import com.nexora.common.exception.BusinessRuleException;
import com.nexora.common.exception.GlobalExceptionHandler;
import com.nexora.common.pagination.PageResponse;
import com.nexora.config.ProblemAccessDeniedHandler;
import com.nexora.config.ProblemAuthenticationEntryPoint;
import com.nexora.config.SecurityConfig;
import com.nexora.report.dto.TicketReportResponse;
import com.nexora.report.dto.TicketReportSummaryResponse;
import com.nexora.report.service.TicketReportService;
import com.nexora.report.service.TicketReportService.ExportResult;
import com.nexora.ticket.entity.TicketStatus;

@WebMvcTest(controllers = TicketReportController.class)
@Import({
        GlobalExceptionHandler.class,
        SecurityConfig.class,
        JwtRoleConverter.class,
        ProblemAuthenticationEntryPoint.class,
        ProblemAccessDeniedHandler.class
})
class TicketReportControllerMvcTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private TicketReportService reportService;

    @MockitoBean
    private JwtDecoder jwtDecoder;

    @MockitoBean
    private IdentityClient identity;

    private static final String URL = "/api/v1/reports/tickets";
    private static final String DATES = "?fromDate=2026-10-01&toDate=2026-10-07";

    private MockHttpServletRequestBuilder request(String role, String suffix) {
        when(identity.get(10)).thenReturn(new UserIdentity(10L, "viewer@example.test", "Viewer",
                "ACTIVE", List.of(role), 1L));
        return get(URL + suffix).with(jwt().jwt(j -> j.subject("10").claim("roles", List.of("ADMIN"))));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "/export"})
    void requiresAuthenticationAndCurrentManagementRole(String path) throws Exception {
        mockMvc.perform(get(URL + path + DATES)).andExpect(status().isUnauthorized());
        for (String role : List.of("REQUESTER", "TECHNICIAN")) {
            mockMvc.perform(request(role, path + DATES))
                    .andExpect(status().isForbidden())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
        }
    }

    @Test
    void managerReceivesSummaryAndPage() throws Exception {
        Map<TicketStatus, Long> counts = new EnumMap<>(TicketStatus.class);
        for (TicketStatus s : TicketStatus.values()) counts.put(s, 0L);
        counts.put(TicketStatus.IN_PROGRESS, 2L);

        TicketReportSummaryResponse summary = new TicketReportSummaryResponse(
                LocalDate.of(2026, 10, 1),
                LocalDate.of(2026, 10, 7),
                "Asia/Bangkok",
                OffsetDateTime.parse("2026-10-07T12:00:00+07:00"),
                2L,
                1L,
                counts
        );
        PageResponse<com.nexora.ticket.dto.response.TicketSummaryResponse> page =
                new PageResponse<>(List.of(), 0, 20, 2L, 1);
        when(reportService.getReport(any())).thenReturn(new TicketReportResponse(summary, page));

        mockMvc.perform(request("MANAGER", DATES))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.summary.totalTickets").value(2))
                .andExpect(jsonPath("$.summary.overdueTickets").value(1))
                .andExpect(jsonPath("$.summary.statusCounts.IN_PROGRESS").value(2))
                .andExpect(jsonPath("$.tickets.totalElements").value(2));
    }

    @Test
    void adminCanExportExactly92Days() throws Exception {
        byte[] csv = "\uFEFFMã phiếu,Tiêu đề\r\n".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        when(reportService.exportReport(any())).thenReturn(new ExportResult("report.csv", csv));

        mockMvc.perform(request("ADMIN", "/export?fromDate=2026-10-01&toDate=2026-12-31"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_TYPE, "text/csv; charset=UTF-8"))
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"report.csv\""))
                .andExpect(content().bytes(csv));
    }

    @ParameterizedTest
    @ValueSource(strings = {"?fromDate=2026-10-01", "?fromDate=2026-02-29&toDate=2026-03-01",
            "?fromDate=2026-10-10&toDate=2026-10-01", "?fromDate=2026-10-01&toDate=2027-01-01",
            DATES + "&unknown=1", DATES + "&fromDate=2026-10-01", DATES + "&priority=high",
            DATES + "&locationId=0", DATES + "&locationId=9223372036854775808"})
    void rejectsInvalidFiltersOnBothEndpoints(String query) throws Exception {
        for (String path : List.of("", "/export")) {
            mockMvc.perform(request("MANAGER", path + query))
                    .andExpect(status().isBadRequest())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {DATES + "&page=-1", DATES + "&page=1&page=1", DATES + "&size=101",
            DATES + "&size=0", "/export" + DATES + "&page=0", "/export" + DATES + "&size=20"})
    void rejectsInvalidPagination(String suffix) throws Exception {
        mockMvc.perform(request("MANAGER", suffix)).andExpect(status().isBadRequest());
    }

    @Test
    void returnsProblemDetailsForOversizeExport() throws Exception {
        when(reportService.exportReport(any())).thenThrow(new BusinessRuleException("Too many tickets."));
        mockMvc.perform(request("MANAGER", "/export" + DATES))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.type").value("https://nexora.app/problems/business-rule-violation"));
    }

    @Test
    void doesNotReturnPartialReportsWhenReferencesAreUnavailable() throws Exception {
        when(reportService.getReport(any())).thenThrow(new IdentityClient.IdentityUnavailableException(null));
        when(reportService.exportReport(any())).thenThrow(new CatalogClient.CatalogUnavailableException());
        for (String path : List.of("", "/export")) {
            mockMvc.perform(request("ADMIN", path + DATES))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.type").value("https://nexora.app/problems/dependency-unavailable"));
        }
    }
}
