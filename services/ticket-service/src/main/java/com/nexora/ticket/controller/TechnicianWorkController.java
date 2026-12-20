package com.nexora.ticket.controller;

import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.nexora.common.pagination.PageResponse;
import com.nexora.ticket.dto.request.TechnicianAssignedTicketsQuery;
import com.nexora.ticket.dto.response.TicketSummaryResponse;
import com.nexora.ticket.service.TechnicianAssignedTicketsService;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;

@RestController
@RequestMapping("/api/v1/technicians/me/assigned-tickets")
@Tag(name = "Technicians")
@SecurityRequirement(name = "bearerAuth")
public class TechnicianWorkController {
    private final TechnicianAssignedTicketsService service;

    public TechnicianWorkController(TechnicianAssignedTicketsService service) {
        this.service = service;
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public PageResponse<TicketSummaryResponse> assignedTickets(@AuthenticationPrincipal Jwt jwt,
            @RequestParam MultiValueMap<String, String> parameters) {
        return service.list(jwt, TechnicianAssignedTicketsQuery.from(parameters));
    }
}
