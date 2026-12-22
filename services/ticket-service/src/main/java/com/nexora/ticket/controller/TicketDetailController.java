package com.nexora.ticket.controller;

import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.nexora.ticket.dto.response.TicketDetailResponse;
import com.nexora.ticket.service.TicketDetailService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Positive;

@RestController
@RequestMapping("/api/v1/tickets")
@Tag(name = "Tickets")
@SecurityRequirement(name = "bearerAuth")
@ApiResponses({
        @ApiResponse(responseCode = "400", description = "Invalid parameters", content = @Content(
                mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(implementation = ProblemDetail.class))),
        @ApiResponse(responseCode = "401", description = "Authentication required", content = @Content(
                mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(implementation = ProblemDetail.class))),
        @ApiResponse(responseCode = "403", description = "Insufficient role permissions", content = @Content(
                mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(implementation = ProblemDetail.class)))
})
public class TicketDetailController {
    private final TicketDetailService service;

    public TicketDetailController(TicketDetailService service) {
        this.service = service;
    }

    @GetMapping(value = "/{ticketId}", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Read a visible ticket", description = "Stored form, verbatim JSON values, ordered history "
            + "and assignmentHistory ordered by assignedAt DESC, id DESC, including ended assignments. "
            + "and REPORT_EVIDENCE/WORK_RESULT metadata. currentAssignment is the active assignment (endedAt=null), "
            + "or explicitly null when none exists. No storage keys or file URLs. "
            + "Missing and invisible tickets return the same safe 404.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Read-only ticket detail"),
            @ApiResponse(responseCode = "404", description = "Ticket unavailable", content = @Content(
                    mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(implementation = ProblemDetail.class)))
    })
    public TicketDetailResponse detail(@AuthenticationPrincipal Jwt jwt, @PathVariable @Positive Long ticketId) {
        return service.detail(jwt, ticketId);
    }
}
