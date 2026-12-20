package com.nexora.ticket.service;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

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
    private final CatalogClient catalog;

    public TicketListService(TicketRepository tickets, IdentityClient identity, CatalogClient catalog) {
        this.tickets = tickets;
        this.identity = identity;
        this.catalog = catalog;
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
        List<Ticket> rows = page.getContent();
        if (rows.isEmpty())
            return new PageResponse<>(List.of(), page.getNumber(), page.getSize(),
                    page.getTotalElements(), page.getTotalPages());

        List<Long> locationIds = rows.stream().map(Ticket::getLocationId).distinct().toList();
        List<Long> assetIds = rows.stream().map(Ticket::getAssetId).filter(java.util.Objects::nonNull)
                .distinct().toList();
        var references = catalog.resolveBatch(locationIds, assetIds);
        Map<Long, LocationReference> locations = references.locations().stream()
                .collect(Collectors.toMap(LocationReference::id, Function.identity()));
        Map<Long, AssetReference> assets = references.assets().stream()
                .collect(Collectors.toMap(AssetReference::id, Function.identity()));
        Map<Long, UserIdentity> reporters = identity.resolveBatch(rows.stream()
                        .map(Ticket::getReporterId).distinct().toList()).stream()
                .collect(Collectors.toMap(UserIdentity::id, Function.identity()));

        List<TicketSummaryResponse> content = rows.stream().map(ticket -> {
            LocationReference location = locations.get(ticket.getLocationId());
            AssetReference asset = ticket.getAssetId() == null ? null : assets.get(ticket.getAssetId());
            UserIdentity reporter = reporters.get(ticket.getReporterId());
            if (location == null || reporter == null || (ticket.getAssetId() != null && asset == null))
                throw new CatalogClient.CatalogUnavailableException();
            return new TicketSummaryResponse(ticket.getId(), ticket.getTicketNumber(), ticket.getTitle(),
                    ticket.getStatus(), ticket.getPriority(),
                    new TicketSummaryResponse.CatalogReference(ticket.getCategory().getId(),
                            ticket.getCategory().getCode(), ticket.getCategory().getName()),
                    new TicketSummaryResponse.CatalogReference(location.id(), location.code(), location.name()),
                    asset == null ? null : new TicketSummaryResponse.AssetReference(asset.id(), asset.assetCode()),
                    new TicketSummaryResponse.UserReference(reporter.id(), reporter.fullName()),
                    ticket.getSlaDueAt(), ticket.getCreatedAt(), ticket.getUpdatedAt());
        }).toList();
        return new PageResponse<>(content, page.getNumber(), page.getSize(),
                page.getTotalElements(), page.getTotalPages());
    }
}
