package com.nexora.user.entity;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import jakarta.validation.constraints.Positive;

@Entity
@Table(name = "technician_profiles", schema = "dbo")
public class TechnicianProfile {

    public static final int DEFAULT_MAX_ACTIVE_TICKETS = 5;

    @Id
    @Column(name = "technician_id")
    private Long technicianId;

    @Positive
    @Column(name = "max_active_tickets", nullable = false)
    private int maxActiveTickets = DEFAULT_MAX_ACTIVE_TICKETS;

    @Column(nullable = false)
    private boolean available = true;

    @Version
    @Column(nullable = false)
    private Long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    @OneToMany(mappedBy = "technician", fetch = FetchType.LAZY)
    private List<TechnicianSkill> skillAssignments = new ArrayList<>();

    @OneToMany(mappedBy = "technician", fetch = FetchType.LAZY)
    private List<TechnicianServiceArea> serviceAreas = new ArrayList<>();

    protected TechnicianProfile() {
    }

    public TechnicianProfile(Long technicianId) {
        this(technicianId, DEFAULT_MAX_ACTIVE_TICKETS, true);
    }

    public TechnicianProfile(Long technicianId, int maxActiveTickets, boolean available) {
        this.technicianId = Objects.requireNonNull(technicianId, "technicianId is required");
        this.maxActiveTickets = requirePositiveCapacity(maxActiveTickets);
        this.available = available;
    }

    public void changeAvailability(boolean available) {
        this.available = available;
    }

    public void changeMaxActiveTickets(int maxActiveTickets) {
        this.maxActiveTickets = requirePositiveCapacity(maxActiveTickets);
    }

    @PrePersist
    void initializeTimestamps() {
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        if (createdAt == null) {
            createdAt = now;
        }
        updatedAt = now;
    }

    @PreUpdate
    void updateTimestamp() {
        updatedAt = OffsetDateTime.now(ZoneOffset.UTC);
    }

    private static int requirePositiveCapacity(int maxActiveTickets) {
        if (maxActiveTickets <= 0) {
            throw new IllegalArgumentException("maxActiveTickets must be greater than zero");
        }
        return maxActiveTickets;
    }

    public Long getTechnicianId() {
        return technicianId;
    }

    public int getMaxActiveTickets() {
        return maxActiveTickets;
    }

    public boolean isAvailable() {
        return available;
    }

    public Long getVersion() {
        return version;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public OffsetDateTime getUpdatedAt() {
        return updatedAt;
    }

    public List<TechnicianSkill> getSkillAssignments() {
        return Collections.unmodifiableList(skillAssignments);
    }

    public List<TechnicianServiceArea> getServiceAreas() {
        return Collections.unmodifiableList(serviceAreas);
    }
}
