package com.nexora.dashboard.controller;

import java.util.Arrays;
import java.util.stream.Collectors;

import org.springframework.http.ProblemDetail;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.nexora.common.exception.UnsupportedFilterException;
import com.nexora.dashboard.application.DashboardSummaryService;
import com.nexora.dashboard.application.DashboardViewer;
import com.nexora.dashboard.dto.DashboardSummaryResponse;
import com.nexora.identity.CurrentIdentityFilter;
import com.nexora.identity.IdentityClient.UserIdentity;
import com.nexora.user.entity.RoleCode;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;

@RestController
@SecurityRequirement(name = "bearerAuth")
public class DashboardController {
    private final DashboardSummaryService service;

    public DashboardController(DashboardSummaryService service) {
        this.service = service;
    }

    @GetMapping(value = "/api/v1/dashboard/summary", produces = "application/json")
    @Operation(summary = "Read role-scoped Dashboard metrics", description = "No parameters. Current roles from Identity "
            + "define a union of own reports and current/historical assignments; Manager/Admin see all. "
            + "Open statuses: SUBMITTED/UNDER_REVIEW/ASSIGNED/IN_PROGRESS/REOPENED. SLA includes overdue and "
            + "exactly now+2h. Resolved counts use resolvedAt within the Bangkok ISO week, regardless of status. "
            + "One server instant anchors all metrics and generatedAt (+07:00). Empty scope returns zero, not 404.")
    @ApiResponses({
        @ApiResponse(responseCode = "200", content = @Content(mediaType = "application/json", schema = @Schema(implementation = DashboardSummaryResponse.class))),
        @ApiResponse(responseCode = "400", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class))),
        @ApiResponse(responseCode = "401", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class))),
        @ApiResponse(responseCode = "403", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class))),
        @ApiResponse(responseCode = "500", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class))),
        @ApiResponse(responseCode = "503", description = "Identity unavailable", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))})
    public DashboardSummaryResponse summary(
            @Parameter(hidden = true) @RequestAttribute(CurrentIdentityFilter.CURRENT_USER) UserIdentity user,
            @Parameter(hidden = true) @RequestParam MultiValueMap<String, String> parameters) {
        if (!parameters.isEmpty()) throw new UnsupportedFilterException("Query parameters are not supported.");
        var roles = Arrays.stream(RoleCode.values()).filter(role -> user.roles().contains(role.name()))
                .collect(Collectors.toSet());
        return service.getSummary(new DashboardViewer(user.id(), roles));
    }
}
