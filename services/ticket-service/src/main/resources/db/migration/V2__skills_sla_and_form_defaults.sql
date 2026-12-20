CREATE TABLE dbo.skills (
    id BIGINT IDENTITY(1,1) NOT NULL PRIMARY KEY,
    code VARCHAR(50) NOT NULL UNIQUE,
    name NVARCHAR(150) NOT NULL,
    active BIT NOT NULL CONSTRAINT df_skills_active DEFAULT 1,
    created_at DATETIMEOFFSET(7) NOT NULL CONSTRAINT df_skills_created_at DEFAULT SYSUTCDATETIME(),
    updated_at DATETIMEOFFSET(7) NOT NULL CONSTRAINT df_skills_updated_at DEFAULT SYSUTCDATETIME()
);

CREATE TABLE dbo.sla_policies (
    id BIGINT IDENTITY(1,1) NOT NULL PRIMARY KEY,
    policy_name NVARCHAR(150) NOT NULL UNIQUE,
    priority VARCHAR(20) NOT NULL,
    resolution_minutes INT NOT NULL,
    pause_waiting_requester BIT NOT NULL CONSTRAINT df_sla_policies_pause_requester DEFAULT 0,
    active BIT NOT NULL CONSTRAINT df_sla_policies_active DEFAULT 1,
    created_at DATETIMEOFFSET(7) NOT NULL CONSTRAINT df_sla_policies_created_at DEFAULT SYSUTCDATETIME(),
    updated_at DATETIMEOFFSET(7) NOT NULL CONSTRAINT df_sla_policies_updated_at DEFAULT SYSUTCDATETIME(),
    CONSTRAINT ck_sla_policies_priority CHECK (priority IN ('LOW','NORMAL','HIGH','URGENT')),
    CONSTRAINT ck_sla_policies_resolution_minutes CHECK (resolution_minutes > 0)
);

ALTER TABLE dbo.incident_categories ADD created_by BIGINT NULL;
ALTER TABLE dbo.category_form_versions ADD
    requires_equipment BIT NOT NULL CONSTRAINT df_category_form_versions_requires_equipment DEFAULT 0,
    min_attachment_count INT NOT NULL CONSTRAINT df_category_form_versions_min_attachments DEFAULT 0,
    default_skill_id BIGINT NULL,
    default_sla_policy_id BIGINT NULL;
GO
ALTER TABLE dbo.category_form_versions ADD
    CONSTRAINT ck_category_form_versions_min_attachments CHECK (min_attachment_count >= 0),
    CONSTRAINT fk_category_form_versions_default_skill FOREIGN KEY (default_skill_id) REFERENCES dbo.skills(id),
    CONSTRAINT fk_category_form_versions_default_sla FOREIGN KEY (default_sla_policy_id) REFERENCES dbo.sla_policies(id);
CREATE INDEX idx_category_form_versions_default_skill
    ON dbo.category_form_versions (default_skill_id) WHERE default_skill_id IS NOT NULL;
