package com.nexora.ticket.controller;

import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.nexora.ticket.dto.response.TicketDetailResponse;
import com.nexora.ticket.service.TicketDetailService;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Positive;

@RestController
@RequestMapping("/api/v1/tickets")
@Tag(name = "Tickets")
@SecurityRequirement(name = "bearerAuth")
public class TicketDetailController {
    private final TicketDetailService service;

    public TicketDetailController(TicketDetailService service) {
        this.service = service;
    }

    @GetMapping(value = "/{ticketId}", produces = MediaType.APPLICATION_JSON_VALUE)
    public TicketDetailResponse detail(@AuthenticationPrincipal Jwt jwt, @PathVariable @Positive Long ticketId) {
        return service.detail(jwt, ticketId);
    }
}
