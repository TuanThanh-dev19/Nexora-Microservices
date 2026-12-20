package com.nexora.user.entity;

import java.util.Objects;


import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MapsId;
import jakarta.persistence.Table;

@Entity
@Table(name = "technician_service_areas", schema = "dbo")
public class TechnicianServiceArea {

    @EmbeddedId
    private TechnicianServiceAreaId id;

    @MapsId("technicianId")
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "technician_id", nullable = false)
    private TechnicianProfile technician;

    @jakarta.persistence.Column(name = "location_id", insertable = false, updatable = false)
    private Long locationId;

    protected TechnicianServiceArea() {
    }

    public TechnicianServiceArea(TechnicianProfile technician, Long locationId) {
        this.technician = Objects.requireNonNull(technician, "technician is required");
        this.locationId = Objects.requireNonNull(locationId, "locationId is required");
        this.id = new TechnicianServiceAreaId(
                Objects.requireNonNull(
                        technician.getTechnicianId(),
                        "technician must be persisted before assigning a service area"),
                locationId);
    }

    public TechnicianServiceAreaId getId() {
        return id;
    }

    public TechnicianProfile getTechnician() {
        return technician;
    }

    public Long getLocationId() {
        return locationId;
    }
}
