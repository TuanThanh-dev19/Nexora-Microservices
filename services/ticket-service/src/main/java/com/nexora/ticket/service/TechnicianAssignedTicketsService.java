package com.nexora.ticket.service;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.springframework.data.domain.Page;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.nexora.catalog.CatalogClient;
import com.nexora.catalog.CatalogClient.AssetReference;
import com.nexora.catalog.CatalogClient.LocationReference;
import com.nexora.common.pagination.PageResponse;
import com.nexora.identity.IdentityClient;
import com.nexora.identity.IdentityClient.UserIdentity;
import com.nexora.ticket.dto.request.TechnicianAssignedTicketsQuery;
import com.nexora.ticket.dto.response.TicketActionResultResponse.CurrentAssignmentResponse;
import com.nexora.ticket.dto.response.TicketActionResultResponse.TechnicianSummary;
import com.nexora.ticket.dto.response.TicketActionResultResponse.UserSummary;
import com.nexora.ticket.dto.response.TicketSummaryResponse;
import com.nexora.ticket.entity.Ticket;
import com.nexora.ticket.entity.TicketAssignment;
import com.nexora.ticket.repository.TicketAssignmentRepository;
import com.nexora.ticket.repository.TicketRepository;
import com.nexora.ticket.repository.TicketSpecifications;

@Service
@Transactional(readOnly = true)
public class TechnicianAssignedTicketsService {
    private final IdentityClient identity;
    private final CatalogClient catalog;
    private final TicketRepository tickets;
    private final TicketAssignmentRepository assignments;

    public TechnicianAssignedTicketsService(IdentityClient identity, CatalogClient catalog,
            TicketRepository tickets, TicketAssignmentRepository assignments) {
        this.identity = identity;
        this.catalog = catalog;
        this.tickets = tickets;
        this.assignments = assignments;
    }

    public PageResponse<TicketSummaryResponse> list(Jwt jwt, TechnicianAssignedTicketsQuery query) {
        if (jwt == null) throw new BadCredentialsException("Authentication required.");
        long viewerId;
        try {
            viewerId = Long.parseLong(jwt.getSubject());
        } catch (NumberFormatException exception) {
            throw new BadCredentialsException("Invalid identity.");
        }
        UserIdentity viewer = identity.get(viewerId);
        if (viewer == null || !"ACTIVE".equals(viewer.status()))
            throw new BadCredentialsException("Authentication required.");
        if (!viewer.roles().contains("TECHNICIAN"))
            throw new AccessDeniedException("Only technicians can access assigned tickets.");

        Page<Ticket> page = tickets.findAll(TicketSpecifications.currentTechnicianWork(
                viewerId, query.status(), query.priority(), query.locationId()), query.pageable());
        List<Ticket> rows = page.getContent();
        if (rows.isEmpty()) return new PageResponse<>(List.of(), page.getNumber(), page.getSize(),
                page.getTotalElements(), page.getTotalPages());

        List<TicketAssignment> active = assignments.findByTicketIdInAndEndedAtIsNull(
                rows.stream().map(Ticket::getId).toList());
        Map<Long, TicketAssignment> assignmentByTicket = active.stream()
                .collect(Collectors.toMap(TicketAssignment::getTicketId, Function.identity()));
        var references = catalog.resolveBatch(rows.stream().map(Ticket::getLocationId).distinct().toList(),
                rows.stream().map(Ticket::getAssetId).filter(Objects::nonNull).distinct().toList());
        Map<Long, LocationReference> locations = references.locations().stream()
                .collect(Collectors.toMap(LocationReference::id, Function.identity()));
        Map<Long, AssetReference> assets = references.assets().stream()
                .collect(Collectors.toMap(AssetReference::id, Function.identity()));
        List<Long> userIds = Stream.concat(rows.stream().map(Ticket::getReporterId),
                        active.stream().flatMap(a -> Stream.of(a.getTechnicianId(), a.getAssignedBy())))
                .distinct().toList();
        Map<Long, UserIdentity> users = identity.resolveBatch(userIds).stream()
                .collect(Collectors.toMap(UserIdentity::id, Function.identity()));

        List<TicketSummaryResponse> content = rows.stream().map(ticket -> {
            TicketAssignment assignment = assignmentByTicket.get(ticket.getId());
            LocationReference location = locations.get(ticket.getLocationId());
            AssetReference asset = ticket.getAssetId() == null ? null : assets.get(ticket.getAssetId());
            UserIdentity reporter = users.get(ticket.getReporterId());
            if (assignment == null || location == null ||
                    (ticket.getAssetId() != null && asset == null))
                throw new CatalogClient.CatalogUnavailableException();
            UserIdentity technician = users.get(assignment.getTechnicianId());
            UserIdentity assignedBy = users.get(assignment.getAssignedBy());
            if (reporter == null || technician == null || assignedBy == null)
                throw new IdentityClient.IdentityUnavailableException(null);
            CurrentAssignmentResponse current = new CurrentAssignmentResponse(assignment.getId(),
                    ticket.getId(), new TechnicianSummary(technician.id(), technician.fullName()),
                    new UserSummary(assignedBy.id(), assignedBy.fullName()), assignment.getAssignedAt(),
                    assignment.getAcceptedAt(), assignment.getEndedAt(), assignment.getEndReason(),
                    assignment.getOverrideReason());
            return new TicketSummaryResponse(ticket.getId(), ticket.getTicketNumber(), ticket.getTitle(),
                    ticket.getStatus(), ticket.getPriority(),
                    new TicketSummaryResponse.CatalogReference(ticket.getCategory().getId(),
                            ticket.getCategory().getCode(), ticket.getCategory().getName()),
                    new TicketSummaryResponse.CatalogReference(location.id(), location.code(), location.name()),
                    asset == null ? null : new TicketSummaryResponse.AssetReference(asset.id(), asset.assetCode()),
                    new TicketSummaryResponse.UserReference(reporter.id(), reporter.fullName()),
                    ticket.getSlaDueAt(), ticket.getCreatedAt(), ticket.getUpdatedAt(), current);
        }).toList();
        return new PageResponse<>(content, page.getNumber(), page.getSize(),
                page.getTotalElements(), page.getTotalPages());
    }
}
