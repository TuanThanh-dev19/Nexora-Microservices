package com.nexora.ticket.service;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.nexora.catalog.CatalogClient;
import com.nexora.catalog.CatalogClient.LocationReference;
import com.nexora.common.exception.ResourceNotFoundException;
import com.nexora.identity.IdentityClient;
import com.nexora.identity.IdentityClient.UserIdentity;
import com.nexora.ticket.entity.Ticket;
import com.nexora.ticket.repository.TicketAssignmentRepository;
import com.nexora.user.entity.TechnicianProfile;
import com.nexora.user.repository.TechnicianProfileRepository;
import com.nexora.user.repository.TechnicianServiceAreaRepository;
import com.nexora.user.repository.TechnicianSkillRepository;

@Service
public class TechnicianEligibilityService {
    private final IdentityClient identity;
    private final CatalogClient catalog;
    private final TechnicianProfileRepository profiles;
    private final TechnicianSkillRepository skills;
    private final TechnicianServiceAreaRepository areas;
    private final TicketAssignmentRepository assignments;
    private final JdbcTemplate jdbc;

    public TechnicianEligibilityService(IdentityClient identity, CatalogClient catalog,
            TechnicianProfileRepository profiles, TechnicianSkillRepository skills,
            TechnicianServiceAreaRepository areas, TicketAssignmentRepository assignments,
            JdbcTemplate jdbc) {
        this.identity = identity;
        this.catalog = catalog;
        this.profiles = profiles;
        this.skills = skills;
        this.areas = areas;
        this.assignments = assignments;
        this.jdbc = jdbc;
    }

    /** Caller holds the Ticket lock. Profile lock serializes all capacity decisions for this user. */
    @Transactional
    public Evaluation evaluateForAssignment(Ticket ticket, Long technicianId) {
        UserIdentity user = identity.get(technicianId);
        if (user == null) throw new ResourceNotFoundException("User not found: " + technicianId);
        if (user.roles().contains("TECHNICIAN")) {
            jdbc.update("""
                    INSERT INTO dbo.technician_profiles (technician_id)
                    SELECT ? WHERE NOT EXISTS
                        (SELECT 1 FROM dbo.technician_profiles WITH (UPDLOCK, HOLDLOCK)
                         WHERE technician_id = ?)
                    """, technicianId, technicianId);
        }
        TechnicianProfile profile = profiles.findByIdForUpdate(technicianId).orElse(null);
        return evaluate(ticket, user, profile);
    }

    @Transactional(readOnly = true)
    public Evaluation evaluate(Ticket ticket, UserIdentity user, TechnicianProfile profile) {
        Set<String> reasons = new java.util.LinkedHashSet<>();
        if (!"ACTIVE".equals(user.status())) reasons.add("USER_INACTIVE");
        if (!user.roles().contains("TECHNICIAN")) reasons.add("MISSING_TECHNICIAN_ROLE");
        if (profile == null) {
            reasons.add("MISSING_TECHNICIAN_PROFILE");
            return new Evaluation(user, null, List.copyOf(reasons));
        }
        if (!profile.isAvailable()) reasons.add("UNAVAILABLE");
        if (assignments.countActiveAssignmentsByTechnicianId(user.id()) >= profile.getMaxActiveTickets())
            reasons.add("CAPACITY_REACHED");
        if (ticket.getRequiredSkill() != null) {
            Long required = ticket.getRequiredSkill().getId();
            boolean hasSkill = skills.findByTechnicianIdWithSkill(user.id()).stream()
                    .anyMatch(row -> row.getSkill().getId().equals(required) && row.getSkill().isActive());
            if (!hasSkill) reasons.add("SKILL_MISMATCH");
        }
        Set<Long> ancestorIds = catalog.locationAncestry(ticket.getLocationId()).stream()
                .map(LocationReference::id).collect(Collectors.toSet());
        List<Long> areaIds = areas.findByTechnicianIdWithLocation(user.id()).stream()
                .map(row -> row.getLocationId()).distinct().toList();
        Map<Long, LocationReference> areaLocations = catalog.locations(areaIds).stream()
                .collect(Collectors.toMap(LocationReference::id, Function.identity()));
        boolean hasCoverage = areaIds.stream().anyMatch(id -> {
            LocationReference location = areaLocations.get(id);
            return location != null && location.active() && ancestorIds.contains(id);
        });
        if (!hasCoverage) reasons.add("COVERAGE_MISMATCH");
        return new Evaluation(user, profile, List.copyOf(reasons));
    }

    public record Evaluation(UserIdentity user, TechnicianProfile profile, List<String> reasons) {
        public boolean eligible() { return reasons.isEmpty(); }
    }
}
