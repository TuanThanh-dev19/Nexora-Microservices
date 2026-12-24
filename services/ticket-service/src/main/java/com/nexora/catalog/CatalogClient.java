package com.nexora.catalog;

import java.util.List;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;

import com.nexora.common.InternalRest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import com.nexora.common.exception.ResourceNotFoundException;

@Component
public class CatalogClient {
    private final RestClient client;

    public CatalogClient(@Value("${app.catalog.url}") String url,
            @Value("${app.internal.service-key}") String serviceKey) {
        this.client = InternalRest.create(url, serviceKey);
    }

    public List<LocationReference> locations(List<Long> ids) {
        if (ids.isEmpty()) return List.of();
        if (ids.size() > 200) {
            java.util.ArrayList<LocationReference> all = new java.util.ArrayList<>();
            for (int from = 0; from < ids.size(); from += 200)
                all.addAll(locations(ids.subList(from, Math.min(from + 200, ids.size()))));
            return all;
        }
        return resolveBatch(ids, List.of()).locations();
    }

    public List<AssetReference> assets(List<Long> ids) {
        if (ids.isEmpty()) return List.of();
        if (ids.size() > 200) {
            java.util.ArrayList<AssetReference> all = new java.util.ArrayList<>();
            for (int from = 0; from < ids.size(); from += 200)
                all.addAll(assets(ids.subList(from, Math.min(from + 200, ids.size()))));
            return all;
        }
        return resolveBatch(List.of(), ids).assets();
    }

    public TicketReferences validateTicket(Long locationId, Long assetId) {
        try {
            TicketReferences result = client.post().uri("/internal/v1/references/validate-ticket")
                    .body(new TicketReferenceRequest(locationId, assetId)).retrieve()
                    .body(TicketReferences.class);
            if (result == null || result.location() == null || !locationId.equals(result.location().id())
                    || (assetId == null ? result.asset() != null
                            : result.asset() == null || !assetId.equals(result.asset().id()))) {
                throw new CatalogUnavailableException();
            }
            return result;
        } catch (RestClientResponseException exception) {
            if (exception.getStatusCode().value() == 404) {
                if (assetId == null || locations(List.of(locationId)).isEmpty())
                    throw new ResourceNotFoundException("Location not found.");
                throw new ResourceNotFoundException("Asset not found.");
            }
            throw new CatalogUnavailableException();
        } catch (RestClientException exception) {
            throw new CatalogUnavailableException();
        }
    }

    public ReferenceBatch resolveBatch(List<Long> locationIds, List<Long> assetIds) {
        if (locationIds.size() > 200 || assetIds.size() > 200)
            throw new IllegalArgumentException("Catalog batch limit is 200 per reference type.");
        if (locationIds.isEmpty() && assetIds.isEmpty()) return new ReferenceBatch(List.of(), List.of());
        try {
            ReferenceBatch result = client.post().uri("/internal/v1/references/resolve-batch")
                    .body(new BatchRequest(locationIds, assetIds)).retrieve().body(ReferenceBatch.class);
            if (result == null || result.locations() == null || result.assets() == null)
                throw new CatalogUnavailableException();
            checkIds(result.locations(), locationIds, LocationReference::id);
            checkIds(result.assets(), assetIds, AssetReference::id);
            return result;
        } catch (RestClientException exception) {
            throw new CatalogUnavailableException();
        }
    }

    private static <T> void checkIds(List<T> rows, List<Long> requested, java.util.function.Function<T, Long> id) {
        var remaining = new HashSet<>(requested);
        for (T row : rows) {
            if (row == null || !remaining.remove(id.apply(row))) throw new CatalogUnavailableException();
        }
    }

    /** Resolve a location and its ancestors from Catalog, with cycle and missing-reference checks. */
    public List<LocationReference> locationAncestry(Long locationId) {
        List<LocationReference> ancestry = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        Long cursor = locationId;
        while (cursor != null) {
            if (!seen.add(cursor) || seen.size() > 16) throw new CatalogUnavailableException();
            Long requested = cursor;
            LocationReference location = locations(List.of(requested)).stream()
                    .filter(row -> requested.equals(row.id())).findFirst()
                    .orElseThrow(CatalogUnavailableException::new);
            ancestry.add(location);
            cursor = location.parentId();
        }
        return ancestry;
    }

    public record TicketReferenceRequest(Long locationId, Long assetId) {}
    public record BatchRequest(List<Long> locationIds, List<Long> assetIds) {}
    public record ReferenceBatch(List<LocationReference> locations, List<AssetReference> assets) {}
    public record TicketReferences(LocationReference location, AssetReference asset) {}
    public record LocationReference(Long id, String code, String name, String type,
            Long parentId, boolean active) {}
    public record AssetReference(Long id, String assetCode, String status,
            Long locationId, Long equipmentTypeId, Long version) {}

    public static class CatalogUnavailableException extends RuntimeException {
        public CatalogUnavailableException() { super("Catalog service is temporarily unavailable."); }
    }
}
