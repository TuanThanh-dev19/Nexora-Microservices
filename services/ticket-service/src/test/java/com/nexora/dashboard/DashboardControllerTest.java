package com.nexora.dashboard;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.nexora.config.JwtRoleConverter;
import com.nexora.config.ProblemAccessDeniedHandler;
import com.nexora.config.ProblemAuthenticationEntryPoint;
import com.nexora.config.SecurityConfig;
import com.nexora.dashboard.application.DashboardViewer;
import com.nexora.dashboard.application.DefaultDashboardSummaryService;
import com.nexora.dashboard.controller.DashboardController;
import com.nexora.dashboard.dto.DashboardSummaryResponse;
import com.nexora.dashboard.port.DashboardSummaryQuery;
import com.nexora.identity.IdentityClient;
import com.nexora.identity.IdentityClient.UserIdentity;
import com.nexora.user.entity.RoleCode;

@WebMvcTest(DashboardController.class)
@Import({SecurityConfig.class, DefaultDashboardSummaryService.class, JwtRoleConverter.class,
        ProblemAuthenticationEntryPoint.class, ProblemAccessDeniedHandler.class})
class DashboardControllerTest {
    private static final String URL = "/api/v1/dashboard/summary";
    @Autowired MockMvc mvc;
    @MockitoBean IdentityClient identity;
    @MockitoBean DashboardSummaryQuery query;
    @MockitoBean JwtDecoder decoder;

    private MockHttpServletRequestBuilder request(String suffix) {
        return get(URL + suffix).with(jwt().jwt(j -> j.subject("10").claim("roles", List.of("ADMIN"))));
    }

    private void roles(String... roles) {
        when(identity.get(10)).thenReturn(new UserIdentity(10L, "viewer@example.test", "Viewer",
                "ACTIVE", List.of(roles), 1L));
    }

    @Test
    void usesOnlyCurrentIdentityRolesEvenWithAdminClaim() throws Exception {
        roles("REQUESTER", "TECHNICIAN");
        when(query.query(any())).thenReturn(new DashboardSummaryResponse(2, 1, 1, 0,
                OffsetDateTime.parse("2026-10-15T10:30:00+07:00")));
        mvc.perform(request("")).andExpect(status().isOk())
                .andExpect(jsonPath("$.openTickets").value(2))
                .andExpect(jsonPath("$.generatedAt").value("2026-10-15T10:30:00+07:00"));
        verify(identity).get(10);
        verify(query).query(new DashboardViewer(10L, Set.of(RoleCode.REQUESTER, RoleCode.TECHNICIAN)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"?role=ADMIN", "?userId=1", "?fromDate=2026-10-01", "?x=", "?role=ADMIN&role=REQUESTER"})
    void rejectsAllQueryParameters(String params) throws Exception {
        roles("MANAGER");
        mvc.perform(request(params)).andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("https://nexora.app/problems/unsupported-filter"));
        verifyNoInteractions(query);
    }

    @Test
    void rejectsMissingTokenInactiveAccountAndNoRoles() throws Exception {
        mvc.perform(get(URL)).andExpect(status().isUnauthorized());
        roles();
        mvc.perform(request("")).andExpect(status().isForbidden());
        when(identity.get(10)).thenReturn(new UserIdentity(10L, null, null, "DISABLED", List.of("ADMIN"), 2L));
        mvc.perform(request("")).andExpect(status().isUnauthorized());
        verifyNoInteractions(query);
    }

    @Test
    void doesNotQueryTicketsDuringIdentityOutage() throws Exception {
        when(identity.get(10)).thenThrow(new IdentityClient.IdentityUnavailableException(null));
        mvc.perform(request("")).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.type").value("https://nexora.app/problems/dependency-unavailable"));
        verifyNoInteractions(query);
    }

    @Test
    void doesNotReturnZeroCountsOrLeakSqlOnDatabaseFailure() throws Exception {
        roles("ADMIN");
        when(query.query(any())).thenThrow(new DataAccessResourceFailureException("SQL failure"));
        mvc.perform(request("")).andExpect(status().isInternalServerError())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.detail").value("Dashboard metrics could not be loaded."))
                .andExpect(jsonPath("$.openTickets").doesNotExist());
    }
}
