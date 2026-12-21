package com.nexora.ticket.service;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import com.nexora.catalog.CatalogClient;
import com.nexora.catalog.CatalogClient.AssetReference;
import com.nexora.catalog.CatalogClient.LocationReference;
import com.nexora.identity.IdentityClient;
import com.nexora.identity.IdentityClient.UserIdentity;
import com.nexora.ticket.dto.response.TicketSummaryResponse;
import com.nexora.ticket.entity.Ticket;

@Component
public class TicketSummaryResolver {
    private final IdentityClient identity;
    private final CatalogClient catalog;

    public TicketSummaryResolver(IdentityClient identity, CatalogClient catalog) {
        this.identity = identity;
        this.catalog = catalog;
    }

    public List<TicketSummaryResponse> resolvePage(List<Ticket> rows) {
        return resolve(rows, true);
    }

    // CSV has no asset column. locations() and resolveBatch() chunk large exports internally.
    public List<TicketSummaryResponse> resolveForExport(List<Ticket> rows) {
        return resolve(rows, false);
    }

    private List<TicketSummaryResponse> resolve(List<Ticket> rows, boolean includeAssets) {
        if (rows.isEmpty()) return List.of();
        List<Long> locationIds = rows.stream().map(Ticket::getLocationId).distinct().toList();
        List<Long> assetIds = includeAssets ? rows.stream().map(Ticket::getAssetId).filter(java.util.Objects::nonNull)
                .distinct().toList() : List.of();
        var references = includeAssets
                ? catalog.resolveBatch(locationIds, assetIds)
                : new CatalogClient.ReferenceBatch(catalog.locations(locationIds), List.of());
        Map<Long, LocationReference> locations = references.locations().stream()
                .collect(Collectors.toMap(LocationReference::id, Function.identity()));
        Map<Long, AssetReference> assets = references.assets().stream()
                .collect(Collectors.toMap(AssetReference::id, Function.identity()));
        Map<Long, UserIdentity> reporters = identity.resolveBatch(rows.stream()
                        .map(Ticket::getReporterId).distinct().toList()).stream()
                .collect(Collectors.toMap(UserIdentity::id, Function.identity()));

        return rows.stream().map(ticket -> {
            LocationReference location = locations.get(ticket.getLocationId());
            AssetReference asset = ticket.getAssetId() == null ? null : assets.get(ticket.getAssetId());
            UserIdentity reporter = reporters.get(ticket.getReporterId());
            if (reporter == null) throw new IdentityClient.IdentityUnavailableException(null);
            if (location == null || (includeAssets && ticket.getAssetId() != null && asset == null))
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
    }
}
