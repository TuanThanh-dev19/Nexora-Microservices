package com.nexora.user.dto;

import java.time.OffsetDateTime;
import java.util.List;

import com.nexora.user.entity.TechnicianProfile;
import com.nexora.user.entity.TechnicianServiceArea;
import com.nexora.user.entity.TechnicianSkill;
import com.nexora.identity.IdentityClient.UserIdentity;
import com.nexora.catalog.CatalogClient.LocationReference;
import java.util.Map;

public record TechnicianProfileResponse(
        Long technicianId,
        String email,
        String fullName,
        boolean available,
        int maxActiveTickets,
        Long version,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt,
        List<TechnicianSkillResponse> skills,
        List<TechnicianServiceAreaResponse> serviceAreas
) {
    public static TechnicianProfileResponse from(
            TechnicianProfile profile,
            List<TechnicianSkill> skills,
            List<TechnicianServiceArea> serviceAreas,
            UserIdentity user,
            Map<Long, LocationReference> locations
    ) {
        List<TechnicianSkillResponse> skillResponses = skills != null
                ? skills.stream().map(TechnicianSkillResponse::from).toList()
                : List.of();

        List<TechnicianServiceAreaResponse> areaResponses = serviceAreas != null
                ? serviceAreas.stream().map(area -> TechnicianServiceAreaResponse.from(
                        area, locations.get(area.getLocationId())))
                        .sorted(java.util.Comparator.comparing(TechnicianServiceAreaResponse::locationName,
                                java.util.Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER))
                                .thenComparing(TechnicianServiceAreaResponse::locationCode,
                                        java.util.Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER)))
                        .toList()
                : List.of();

        return new TechnicianProfileResponse(
                profile.getTechnicianId(),
                user != null ? user.email() : null,
                user != null ? user.fullName() : null,
                profile.isAvailable(),
                profile.getMaxActiveTickets(),
                profile.getVersion(),
                profile.getCreatedAt(),
                profile.getUpdatedAt(),
                skillResponses,
                areaResponses
        );
    }
}
