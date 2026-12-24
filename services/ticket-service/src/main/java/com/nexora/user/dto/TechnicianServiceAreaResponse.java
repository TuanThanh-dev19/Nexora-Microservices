package com.nexora.user.dto;

import com.nexora.user.entity.TechnicianServiceArea;
import com.nexora.catalog.CatalogClient.LocationReference;

public record TechnicianServiceAreaResponse(
        Long locationId,
        String locationCode,
        String locationName
) {
    public static TechnicianServiceAreaResponse from(TechnicianServiceArea tsa, LocationReference location) {
        return new TechnicianServiceAreaResponse(
                tsa.getLocationId(),
                location == null ? null : location.code(),
                location == null ? null : location.name()
        );
    }
}
