package com.nexora.asset.controller;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import com.nexora.asset.entity.Asset;
import com.nexora.asset.repository.AssetRepository;
import com.nexora.location.entity.Location;
import com.nexora.location.repository.LocationRepository;

import io.swagger.v3.oas.annotations.Hidden;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

@Hidden
@RestController
@RequestMapping("/internal/v1/references")
public class InternalReferenceController {

    private final LocationRepository locations;
    private final AssetRepository assets;
    private final byte[] serviceKey;

    public InternalReferenceController(LocationRepository locations, AssetRepository assets,
            @Value("${app.internal.service-key}") String serviceKey) {
        if (serviceKey.length() < 32) throw new IllegalArgumentException("INTERNAL_SERVICE_KEY is too short");
        this.locations = locations;
        this.assets = assets;
        this.serviceKey = serviceKey.getBytes(StandardCharsets.UTF_8);
    }

    @PostMapping("/validate-ticket")
    @Transactional(readOnly = true)
    public TicketReferences validateTicket(
            @RequestHeader(value = "X-Nexora-Service-Key", required = false) String key,
            @Valid @RequestBody TicketReferenceRequest request) {
        verifyKey(key);
        Location location = locations.findById(request.locationId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Location not found."));
        Asset asset = request.assetId() == null ? null : assets.findWithDetailsById(request.assetId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Asset not found."));
        return new TicketReferences(LocationReference.from(location),
                asset == null ? null : AssetReference.from(asset));
    }

    @PostMapping("/resolve-batch")
    @Transactional(readOnly = true)
    public ReferenceBatch resolveBatch(
            @RequestHeader(value = "X-Nexora-Service-Key", required = false) String key,
            @Valid @RequestBody BatchRequest request) {
        verifyKey(key);
        List<LocationReference> locationRefs = locations.findAllById(request.locationIds()).stream()
                .map(LocationReference::from).toList();
        List<AssetReference> assetRefs = assets.findAllById(request.assetIds()).stream()
                .map(AssetReference::from).toList();
        return new ReferenceBatch(locationRefs, assetRefs);
    }

    private void verifyKey(String key) {
        byte[] supplied = key == null ? new byte[0] : key.getBytes(StandardCharsets.UTF_8);
        if (!MessageDigest.isEqual(serviceKey, supplied))
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
    }

    public record TicketReferenceRequest(@NotNull @Positive Long locationId, @Positive Long assetId) {}
    public record BatchRequest(@NotNull @Size(max = 200) List<Long> locationIds,
            @NotNull @Size(max = 200) List<Long> assetIds) {}
    public record ReferenceBatch(List<LocationReference> locations, List<AssetReference> assets) {}
    public record TicketReferences(LocationReference location, AssetReference asset) {}
    public record LocationReference(Long id, String code, String name, String type,
            Long parentId, boolean active) {
        static LocationReference from(Location location) {
            return new LocationReference(location.getId(), location.getCode(), location.getName(),
                    location.getType().name(), location.getParent() == null ? null : location.getParent().getId(),
                    location.isActive());
        }
    }
    public record AssetReference(Long id, String assetCode, String status,
            Long locationId, Long equipmentTypeId, Long version) {
        static AssetReference from(Asset asset) {
            return new AssetReference(asset.getId(), asset.getAssetCode(), asset.getStatus().name(),
                    asset.getLocation().getId(), asset.getEquipmentType().getId(), asset.getVersion());
        }
    }
}
