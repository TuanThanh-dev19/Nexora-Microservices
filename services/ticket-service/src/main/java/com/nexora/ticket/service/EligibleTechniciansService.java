package com.nexora.ticket.service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.nexora.catalog.CatalogClient;
import com.nexora.catalog.CatalogClient.LocationReference;
import com.nexora.common.exception.ResourceNotFoundException;
import com.nexora.common.pagination.PageResponse;
import com.nexora.identity.IdentityClient;
import com.nexora.identity.IdentityClient.UserIdentity;
import com.nexora.ticket.dto.request.EligibleTechniciansQuery;
import com.nexora.ticket.dto.response.EligibleTechnicianResponse;
import com.nexora.ticket.entity.Ticket;
import com.nexora.ticket.repository.TicketAssignmentRepository;
import com.nexora.ticket.repository.TicketRepository;
import com.nexora.user.entity.TechnicianProfile;
import com.nexora.user.entity.TechnicianServiceArea;
import com.nexora.user.entity.TechnicianSkill;
import com.nexora.user.entity.UserStatus;
import com.nexora.user.repository.TechnicianProfileRepository;
import com.nexora.user.repository.TechnicianServiceAreaRepository;
import com.nexora.user.repository.TechnicianSkillRepository;

@Service
@Transactional(readOnly = true)
public class EligibleTechniciansService {
    private final IdentityClient identity;
    private final CatalogClient catalog;
    private final TicketRepository tickets;
    private final TechnicianProfileRepository profiles;
    private final TechnicianSkillRepository skills;
    private final TechnicianServiceAreaRepository areas;
    private final TicketAssignmentRepository assignments;

    public EligibleTechniciansService(IdentityClient identity, CatalogClient catalog,
            TicketRepository tickets, TechnicianProfileRepository profiles,
            TechnicianSkillRepository skills, TechnicianServiceAreaRepository areas,
            TicketAssignmentRepository assignments) {
        this.identity = identity;
        this.catalog = catalog;
        this.tickets = tickets;
        this.profiles = profiles;
        this.skills = skills;
        this.areas = areas;
        this.assignments = assignments;
    }

    public PageResponse<EligibleTechnicianResponse> list(Jwt jwt, Long ticketId,
            EligibleTechniciansQuery query) {
        if (jwt == null) throw new BadCredentialsException("Authentication required.");
        UserIdentity viewer;
        try {
            viewer = identity.get(Long.parseLong(jwt.getSubject()));
        } catch (NumberFormatException exception) {
            throw new BadCredentialsException("Invalid identity.");
        }
        if (viewer == null || !"ACTIVE".equals(viewer.status()))
            throw new BadCredentialsException("Authentication required.");
        if (!viewer.roles().contains("MANAGER") && !viewer.roles().contains("ADMIN"))
            throw new AccessDeniedException("Only managers and admins can manage ticket assignments.");
        Ticket ticket = tickets.findById(ticketId).orElseThrow(() ->
                new ResourceNotFoundException("The requested ticket is unavailable."));

        List<TechnicianProfile> allProfiles = profiles.findAll();
        Map<Long, UserIdentity> candidates = new LinkedHashMap<>();
        identity.technicians().forEach(user -> candidates.put(user.id(), user));
        identity.resolveBatch(allProfiles.stream().map(TechnicianProfile::getTechnicianId).toList())
                .forEach(user -> candidates.put(user.id(), user));
        String search = query.query() == null ? null : query.query().toLowerCase(Locale.ROOT);
        List<UserIdentity> users = candidates.values().stream()
                .filter(user -> search == null || search.isEmpty()
                        || user.fullName().toLowerCase(Locale.ROOT).contains(search)
                        || user.email().toLowerCase(Locale.ROOT).contains(search))
                .sorted(Comparator.comparing(UserIdentity::fullName, String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(UserIdentity::id)).toList();
        if (users.isEmpty()) return new PageResponse<>(List.of(), query.pageable().getPageNumber(),
                query.pageable().getPageSize(), 0, 0);

        List<Long> ids = users.stream().map(UserIdentity::id).toList();
        Map<Long, TechnicianProfile> profilesById = allProfiles.stream()
                .collect(Collectors.toMap(TechnicianProfile::getTechnicianId, Function.identity()));
        Map<Long, List<TechnicianSkill>> skillsById = skills.findByTechnicianIdInWithSkill(ids).stream()
                .collect(Collectors.groupingBy(row -> row.getTechnician().getTechnicianId()));
        Map<Long, List<TechnicianServiceArea>> areasById = areas.findByTechnicianIdInWithLocation(ids).stream()
                .collect(Collectors.groupingBy(row -> row.getTechnician().getTechnicianId()));
        Map<Long, Integer> activeCounts = new HashMap<>();
        for (Object[] row : assignments.countActiveAssignmentsByTechnicianIds(ids))
            activeCounts.put((Long) row[0], ((Long) row[1]).intValue());

        Set<Long> coveringIds = catalog.locationAncestry(ticket.getLocationId()).stream()
                .map(LocationReference::id).collect(Collectors.toSet());
        List<Long> areaIds = areasById.values().stream().flatMap(Collection::stream)
                .map(TechnicianServiceArea::getLocationId).distinct().toList();
        Map<Long, LocationReference> areaLocations = catalog.locations(areaIds).stream()
                .collect(Collectors.toMap(LocationReference::id, Function.identity()));
        if (areaLocations.size() != areaIds.size()) throw new CatalogClient.CatalogUnavailableException();

        List<EligibleTechnicianResponse> evaluated = users.stream().map(user -> {
            Long id = user.id();
            TechnicianProfile profile = profilesById.get(id);
            List<TechnicianSkill> assignedSkills = skillsById.getOrDefault(id, List.of());
            List<TechnicianServiceArea> assignedAreas = areasById.getOrDefault(id, List.of());
            int active = activeCounts.getOrDefault(id, 0);
            List<EligibleTechnicianResponse.EligibilityReason> reasons = new ArrayList<>();
            if (!"ACTIVE".equals(user.status())) reasons.add(new EligibleTechnicianResponse.EligibilityReason("USER_INACTIVE"));
            boolean hasRole = user.roles().contains("TECHNICIAN");
            if (!hasRole) reasons.add(new EligibleTechnicianResponse.EligibilityReason("MISSING_TECHNICIAN_ROLE"));
            if (profile == null) {
                reasons.add(new EligibleTechnicianResponse.EligibilityReason("MISSING_TECHNICIAN_PROFILE"));
            } else {
                if (!profile.isAvailable()) reasons.add(new EligibleTechnicianResponse.EligibilityReason("UNAVAILABLE"));
                if (active >= profile.getMaxActiveTickets())
                    reasons.add(new EligibleTechnicianResponse.EligibilityReason("CAPACITY_REACHED"));
                if (ticket.getRequiredSkill() != null && assignedSkills.stream().noneMatch(row ->
                        row.getSkill().getId().equals(ticket.getRequiredSkill().getId())
                                && row.getSkill().isActive()))
                    reasons.add(new EligibleTechnicianResponse.EligibilityReason("SKILL_MISMATCH"));
                if (assignedAreas.stream().noneMatch(row -> {
                    LocationReference area = areaLocations.get(row.getLocationId());
                    return area != null && area.active() && coveringIds.contains(area.id());
                })) reasons.add(new EligibleTechnicianResponse.EligibilityReason("COVERAGE_MISMATCH"));
            }
            return new EligibleTechnicianResponse(id, user.fullName(), user.email(),
                    UserStatus.valueOf(user.status()), hasRole, profile != null,
                    profile == null ? null : profile.isAvailable(), active,
                    profile == null ? null : profile.getMaxActiveTickets(),
                    profile == null ? List.of() : assignedSkills.stream().map(row ->
                            new EligibleTechnicianResponse.SkillSummary(row.getSkill().getId(),
                                    row.getSkill().getName())).toList(),
                    profile == null ? List.of() : assignedAreas.stream().map(row ->
                            new EligibleTechnicianResponse.ServiceAreaSummary(row.getLocationId(),
                                    areaLocations.get(row.getLocationId()).name())).toList(), reasons);
        }).toList();
        List<EligibleTechnicianResponse> filtered = evaluated.stream()
                .filter(row -> query.eligibility() == null
                        || (query.eligibility() == EligibleTechniciansQuery.EligibilityFilter.ELIGIBLE)
                            == row.eligibilityReasons().isEmpty()).toList();
        long total = filtered.size();
        int size = query.pageable().getPageSize();
        int page = query.pageable().getPageNumber();
        int from = (int) Math.min(query.pageable().getOffset(), total);
        int to = Math.min(from + size, filtered.size());
        return new PageResponse<>(filtered.subList(from, to), page, size, total,
                total == 0 ? 0 : (int) Math.ceil((double) total / size));
    }
}
