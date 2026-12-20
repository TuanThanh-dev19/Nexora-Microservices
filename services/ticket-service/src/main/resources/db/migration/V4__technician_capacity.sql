CREATE TABLE dbo.technician_profiles (
    technician_id BIGINT NOT NULL,
    max_active_tickets INT NOT NULL CONSTRAINT df_technician_profiles_max_active DEFAULT 5,
    available BIT NOT NULL CONSTRAINT df_technician_profiles_available DEFAULT 1,
    version BIGINT NOT NULL CONSTRAINT df_technician_profiles_version DEFAULT 0,
    created_at DATETIMEOFFSET(7) NOT NULL CONSTRAINT df_technician_profiles_created_at DEFAULT SYSUTCDATETIME(),
    updated_at DATETIMEOFFSET(7) NOT NULL CONSTRAINT df_technician_profiles_updated_at DEFAULT SYSUTCDATETIME(),
    CONSTRAINT pk_technician_profiles PRIMARY KEY (technician_id),
    CONSTRAINT ck_technician_profiles_max_active CHECK (max_active_tickets > 0)
);

CREATE TABLE dbo.technician_skills (
    technician_id BIGINT NOT NULL,
    skill_id BIGINT NOT NULL,
    proficiency_level TINYINT NOT NULL,
    assigned_at DATETIMEOFFSET(7) NOT NULL CONSTRAINT df_technician_skills_assigned_at DEFAULT SYSUTCDATETIME(),
    CONSTRAINT pk_technician_skills PRIMARY KEY (technician_id, skill_id),
    CONSTRAINT fk_technician_skills_profile FOREIGN KEY (technician_id) REFERENCES dbo.technician_profiles(technician_id),
    CONSTRAINT fk_technician_skills_skill FOREIGN KEY (skill_id) REFERENCES dbo.skills(id),
    CONSTRAINT ck_technician_skills_proficiency CHECK (proficiency_level BETWEEN 1 AND 5)
);
CREATE INDEX idx_technician_skills_skill ON dbo.technician_skills (skill_id, proficiency_level DESC);

CREATE TABLE dbo.technician_service_areas (
    technician_id BIGINT NOT NULL,
    location_id BIGINT NOT NULL,
    CONSTRAINT pk_technician_service_areas PRIMARY KEY (technician_id, location_id),
    CONSTRAINT fk_technician_service_areas_profile FOREIGN KEY (technician_id) REFERENCES dbo.technician_profiles(technician_id)
);
CREATE INDEX idx_technician_service_areas_location ON dbo.technician_service_areas (location_id, technician_id);
