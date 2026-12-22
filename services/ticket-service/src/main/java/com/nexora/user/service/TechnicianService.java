package com.nexora.user.service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.nexora.catalog.CatalogClient;
import com.nexora.catalog.CatalogClient.LocationReference;
import com.nexora.common.exception.BusinessRuleException;
import com.nexora.common.exception.ResourceNotFoundException;
import com.nexora.common.exception.StaleWriteException;
import com.nexora.common.pagination.PageResponse;
import com.nexora.identity.IdentityClient;
import com.nexora.identity.IdentityClient.UserIdentity;
import com.nexora.user.dto.TechnicianListQuery;
import com.nexora.user.dto.TechnicianProfileResponse;
import com.nexora.user.dto.TechnicianServiceAreasUpdateRequest;
import com.nexora.user.dto.TechnicianSkillsUpdateRequest;
import com.nexora.user.dto.TechnicianSummaryResponse;
import com.nexora.user.dto.TechnicianUpdateRequest;
import com.nexora.user.entity.Skill;
import com.nexora.user.entity.TechnicianProfile;
import com.nexora.user.entity.TechnicianServiceArea;
import com.nexora.user.entity.TechnicianSkill;
import com.nexora.user.repository.SkillRepository;
import com.nexora.user.repository.TechnicianProfileRepository;
import com.nexora.user.repository.TechnicianServiceAreaRepository;
import com.nexora.user.repository.TechnicianSkillRepository;

@Service
@Transactional
public class TechnicianService {
    private final TechnicianProfileRepository profiles;
    private final TechnicianSkillRepository technicianSkills;
    private final TechnicianServiceAreaRepository serviceAreas;
    private final SkillRepository skills;
    private final IdentityClient identity;
    private final CatalogClient catalog;
    private final JdbcTemplate jdbc;

    public TechnicianService(TechnicianProfileRepository profiles,
            TechnicianSkillRepository technicianSkills,
            TechnicianServiceAreaRepository serviceAreas, SkillRepository skills,
            IdentityClient identity, CatalogClient catalog, JdbcTemplate jdbc) {
        this.profiles = profiles;
        this.technicianSkills = technicianSkills;
        this.serviceAreas = serviceAreas;
        this.skills = skills;
        this.identity = identity;
        this.catalog = catalog;
        this.jdbc = jdbc;
    }

    public PageResponse<TechnicianSummaryResponse> listTechnicians(Jwt jwt, TechnicianListQuery query) {
        UserIdentity viewer = viewer(jwt);
        if (!viewer.roles().contains("MANAGER") && !viewer.roles().contains("ADMIN"))
            throw new AccessDeniedException("Only managers and admins can list technicians.");

        List<UserIdentity> technicianUsers = identity.technicians();
        if (!technicianUsers.isEmpty()) {
            // One bound JSON array avoids a statement per technician and SQL Server's parameter limit.
            String ids = technicianUsers.stream().map(user -> user.id().toString())
                    .collect(Collectors.joining(",", "[", "]"));
            jdbc.update("""
                    INSERT INTO dbo.technician_profiles (technician_id)
                    SELECT candidate.id FROM OPENJSON(?) WITH (id bigint '$') candidate
                    WHERE NOT EXISTS (
                        SELECT 1 FROM dbo.technician_profiles WITH (UPDLOCK, HOLDLOCK)
                        WHERE technician_id = candidate.id
                    )
                    """, ids);
        }
        Map<Long, UserIdentity> users = technicianUsers.stream()
                .collect(Collectors.toMap(UserIdentity::id, Function.identity()));
        String search = query.query() == null ? null : query.query().toLowerCase(Locale.ROOT);
        List<TechnicianSummaryResponse> matches = profiles.findAll().stream()
                .filter(profile -> users.containsKey(profile.getTechnicianId()))
                .filter(profile -> query.available() == null || profile.isAvailable() == query.available())
                .map(profile -> TechnicianSummaryResponse.from(profile, users.get(profile.getTechnicianId())))
                .filter(response -> search == null
                        || response.fullName().toLowerCase(Locale.ROOT).contains(search)
                        || response.email().toLowerCase(Locale.ROOT).contains(search))
                .sorted(Comparator.comparing(TechnicianSummaryResponse::fullName, String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(TechnicianSummaryResponse::technicianId))
                .toList();
        int page = query.pageable().getPageNumber();
        int size = query.pageable().getPageSize();
        int from = (int) Math.min(query.pageable().getOffset(), matches.size());
        int to = Math.min(from + size, matches.size());
        return new PageResponse<>(matches.subList(from, to), page, size, matches.size(),
                (matches.size() + size - 1) / size);
    }

    public TechnicianProfileResponse getProfile(Long technicianId, Long currentUserId, boolean managerOrAdmin) {
        if (!managerOrAdmin && !Objects.equals(technicianId, currentUserId))
            throw new AccessDeniedException("Technicians can only access their own profile");
        UserIdentity user = identity.get(technicianId);
        if (user == null) throw new ResourceNotFoundException("User not found: " + technicianId);
        if (user.roles().contains("TECHNICIAN")) ensureProfile(technicianId);
        TechnicianProfile profile = profiles.findById(technicianId)
                .orElseThrow(() -> new ResourceNotFoundException("Technician profile not found for id: " + technicianId));
        return response(profile, user);
    }

    public TechnicianProfileResponse updateProfile(Long technicianId, TechnicianUpdateRequest request) {
        UserIdentity user = requireTechnician(technicianId);
        TechnicianProfile profile = profiles.findByIdForUpdate(technicianId).orElse(null);
        if (profile != null) {
            checkVersion(profile, request.version());
            profile.changeAvailability(request.available());
            profile.changeMaxActiveTickets(request.maxActiveTickets());
        } else {
            profile = new TechnicianProfile(technicianId, request.maxActiveTickets(), request.available());
        }
        return response(profiles.saveAndFlush(profile), user);
    }

    public TechnicianProfileResponse updateSkills(Long technicianId, TechnicianSkillsUpdateRequest request) {
        TechnicianProfile profile = profiles.findByIdForUpdate(technicianId)
                .orElseThrow(() -> new ResourceNotFoundException("Technician profile not found for id: " + technicianId));
        checkVersion(profile, request.version());
        Set<Long> ids = new HashSet<>();
        for (var item : request.skills()) {
            if (!ids.add(item.skillId()))
                throw new BusinessRuleException("Duplicate skill in request: " + item.skillId());
        }
        List<Skill> found = skills.findAllById(ids);
        if (found.size() != ids.size()) {
            Set<Long> foundIds = found.stream().map(Skill::getId).collect(Collectors.toSet());
            throw new ResourceNotFoundException("Skills not found: "
                    + ids.stream().filter(id -> !foundIds.contains(id)).toList());
        }
        Map<Long, Skill> byId = found.stream().collect(Collectors.toMap(Skill::getId, Function.identity()));
        technicianSkills.deleteByTechnicianId(technicianId);
        technicianSkills.flush();
        technicianSkills.saveAll(request.skills().stream()
                .map(item -> new TechnicianSkill(profile, byId.get(item.skillId()), item.proficiencyLevel()))
                .toList());
        technicianSkills.flush();
        return response(profile, identity.get(technicianId));
    }

    public TechnicianProfileResponse updateServiceAreas(Long technicianId,
            TechnicianServiceAreasUpdateRequest request) {
        TechnicianProfile profile = profiles.findByIdForUpdate(technicianId)
                .orElseThrow(() -> new ResourceNotFoundException("Technician profile not found for id: " + technicianId));
        checkVersion(profile, request.version());
        Set<Long> ids = new HashSet<>(request.locationIds());
        List<LocationReference> found = catalog.locations(new ArrayList<>(ids));
        if (found.size() != ids.size()) {
            Set<Long> foundIds = found.stream().map(LocationReference::id).collect(Collectors.toSet());
            throw new ResourceNotFoundException("Locations not found: "
                    + ids.stream().filter(id -> !foundIds.contains(id)).toList());
        }
        serviceAreas.deleteByTechnicianId(technicianId);
        serviceAreas.flush();
        serviceAreas.saveAll(ids.stream().map(id -> new TechnicianServiceArea(profile, id)).toList());
        serviceAreas.flush();
        return response(profile, identity.get(technicianId));
    }

    private UserIdentity viewer(Jwt jwt) {
        if (jwt == null) throw new BadCredentialsException("Authentication required.");
        try {
            UserIdentity user = identity.get(Long.parseLong(jwt.getSubject()));
            if (user == null || !"ACTIVE".equals(user.status()))
                throw new BadCredentialsException("Authentication required.");
            return user;
        } catch (NumberFormatException exception) {
            throw new BadCredentialsException("Invalid identity.");
        }
    }

    private UserIdentity requireTechnician(Long id) {
        UserIdentity user = identity.get(id);
        if (user == null) throw new ResourceNotFoundException("User not found: " + id);
        if (!user.roles().contains("TECHNICIAN"))
            throw new BusinessRuleException("User " + id + " does not have the TECHNICIAN role");
        return user;
    }

    private void ensureProfile(Long id) {
        jdbc.update("""
                INSERT INTO dbo.technician_profiles (technician_id)
                SELECT ? WHERE NOT EXISTS
                    (SELECT 1 FROM dbo.technician_profiles WITH (UPDLOCK, HOLDLOCK) WHERE technician_id = ?)
                """, id, id);
    }

    private TechnicianProfileResponse response(TechnicianProfile profile, UserIdentity user) {
        Long id = profile.getTechnicianId();
        List<TechnicianSkill> assignedSkills = technicianSkills.findByTechnicianIdWithSkill(id);
        List<TechnicianServiceArea> assignedAreas = serviceAreas.findByTechnicianIdWithLocation(id);
        Map<Long, LocationReference> locations = catalog.locations(assignedAreas.stream()
                        .map(TechnicianServiceArea::getLocationId).distinct().toList()).stream()
                .collect(Collectors.toMap(LocationReference::id, Function.identity()));
        return TechnicianProfileResponse.from(profile, assignedSkills, assignedAreas, user, locations);
    }

    private void checkVersion(TechnicianProfile profile, Long version) {
        if (version != null && !Objects.equals(profile.getVersion(), version)) throw new StaleWriteException();
    }
}
