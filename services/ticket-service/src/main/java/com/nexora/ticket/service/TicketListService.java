package com.nexora.ticket.service;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.data.domain.Page;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.nexora.common.pagination.PageResponse;
import com.nexora.identity.IdentityClient;
import com.nexora.identity.IdentityClient.UserIdentity;
import com.nexora.ticket.dto.request.TicketListQuery;
import com.nexora.ticket.dto.response.TicketSummaryResponse;
import com.nexora.ticket.entity.Ticket;
import com.nexora.ticket.repository.TicketRepository;
import com.nexora.ticket.repository.TicketSpecifications;
import com.nexora.user.entity.RoleCode;

@Service
@Transactional(readOnly = true)
public class TicketListService {
    private final TicketRepository tickets;
    private final IdentityClient identity;
    private final TicketSummaryResolver summaries;

    public TicketListService(TicketRepository tickets, IdentityClient identity, TicketSummaryResolver summaries) {
        this.tickets = tickets;
        this.identity = identity;
        this.summaries = summaries;
    }

    public PageResponse<TicketSummaryResponse> list(Jwt jwt, TicketListQuery query) {
        if (jwt == null) throw new BadCredentialsException("Authentication required.");
        UserIdentity viewer;
        try {
            viewer = identity.get(Long.parseLong(jwt.getSubject()));
        } catch (NumberFormatException exception) {
            throw new BadCredentialsException("Invalid identity.");
        }
        if (viewer == null || !"ACTIVE".equals(viewer.status()))
            throw new BadCredentialsException("Authentication required.");
        Set<RoleCode> roles = Arrays.stream(RoleCode.values())
                .filter(role -> viewer.roles().contains(role.name())).collect(Collectors.toSet());
        if (roles.isEmpty()) throw new AccessDeniedException("No ticket read role.");

        Page<Ticket> page = tickets.findAll(TicketSpecifications.visibleTo(viewer.id(), roles)
                .and(TicketSpecifications.filters(query)), query.pageable());
        return new PageResponse<>(summaries.resolvePage(page.getContent()), page.getNumber(), page.getSize(),
                page.getTotalElements(), page.getTotalPages());
    }
}
