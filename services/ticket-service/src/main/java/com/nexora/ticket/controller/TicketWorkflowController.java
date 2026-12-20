package com.nexora.ticket.controller;

import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.nexora.ticket.dto.request.CloseTicketRequest;
import com.nexora.ticket.dto.request.AssignTicketRequest;
import com.nexora.ticket.dto.request.StartTicketRequest;
import com.nexora.ticket.dto.request.AddWorkLogRequest;
import com.nexora.ticket.dto.request.ResolveTicketRequest;
import com.nexora.ticket.dto.request.ReassignTicketRequest;
import com.nexora.ticket.dto.request.EligibleTechniciansQuery;
import com.nexora.ticket.dto.response.EligibleTechnicianResponse;
import com.nexora.common.pagination.PageResponse;
import com.nexora.ticket.service.EligibleTechniciansService;
import com.nexora.ticket.dto.response.WorkLogResponse;
import com.nexora.ticket.dto.response.WorkLogCreatedResponse;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.http.HttpStatus;
import java.util.List;
import com.nexora.ticket.dto.request.ReviewTicketRequest;
import com.nexora.ticket.dto.response.TicketActionResultResponse;
import com.nexora.ticket.service.TicketWorkflowService;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;

@RestController
@RequestMapping("/api/v1/tickets")
@Tag(name = "Tickets")
@SecurityRequirement(name = "bearerAuth")
public class TicketWorkflowController {
    private final TicketWorkflowService service;
    private final EligibleTechniciansService eligible;

    public TicketWorkflowController(TicketWorkflowService service, EligibleTechniciansService eligible) {
        this.service = service;
        this.eligible = eligible;
    }

    @PostMapping(value = "/{ticketId}/review", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    public TicketActionResultResponse review(@AuthenticationPrincipal Jwt jwt,
            @PathVariable @Positive Long ticketId, @Valid @RequestBody ReviewTicketRequest request) {
        return service.review(jwt, ticketId, request);
    }

    @PostMapping(value = "/{ticketId}/close", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    public TicketActionResultResponse close(@AuthenticationPrincipal Jwt jwt,
            @PathVariable @Positive Long ticketId, @Valid @RequestBody CloseTicketRequest request) {
        return service.close(jwt, ticketId, request);
    }

    @PostMapping(value = "/{ticketId}/assign", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    public TicketActionResultResponse assign(@AuthenticationPrincipal Jwt jwt,
            @PathVariable @Positive Long ticketId, @Valid @RequestBody AssignTicketRequest request) {
        return service.assign(jwt, ticketId, request);
    }

    @PostMapping(value = "/{ticketId}/reassign", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    public TicketActionResultResponse reassign(@AuthenticationPrincipal Jwt jwt,
            @PathVariable @Positive Long ticketId, @Valid @RequestBody ReassignTicketRequest request) {
        return service.reassign(jwt, ticketId, request);
    }

    @GetMapping(value = "/{ticketId}/eligible-technicians", produces = MediaType.APPLICATION_JSON_VALUE)
    public PageResponse<EligibleTechnicianResponse> eligibleTechnicians(@AuthenticationPrincipal Jwt jwt,
            @PathVariable @Positive Long ticketId, @RequestParam MultiValueMap<String, String> parameters) {
        return eligible.list(jwt, ticketId, EligibleTechniciansQuery.from(parameters));
    }

    @PostMapping(value = "/{ticketId}/start", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    public TicketActionResultResponse start(@AuthenticationPrincipal Jwt jwt,
            @PathVariable @Positive Long ticketId, @Valid @RequestBody StartTicketRequest request) {
        return service.start(jwt, ticketId, request);
    }

    @GetMapping(value = "/{ticketId}/work-logs", produces = MediaType.APPLICATION_JSON_VALUE)
    public List<WorkLogResponse> workLogs(@AuthenticationPrincipal Jwt jwt,
            @PathVariable @Positive Long ticketId, @RequestParam MultiValueMap<String, String> parameters) {
        return service.workLogs(jwt, ticketId, parameters);
    }

    @PostMapping(value = "/{ticketId}/work-logs", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public WorkLogCreatedResponse addWorkLog(@AuthenticationPrincipal Jwt jwt,
            @PathVariable @Positive Long ticketId, @Valid @RequestBody AddWorkLogRequest request) {
        return service.addWorkLog(jwt, ticketId, request);
    }

    @PostMapping(value = "/{ticketId}/resolve", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    public TicketActionResultResponse resolve(@AuthenticationPrincipal Jwt jwt,
            @PathVariable @Positive Long ticketId, @Valid @RequestBody ResolveTicketRequest request) {
        return service.resolve(jwt, ticketId, request);
    }
}
