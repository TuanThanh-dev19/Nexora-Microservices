-- Initial category/form/skill/SLA snapshot. Ticket transactional data follows
-- in the later Ticket Operations cutover after its schema and APIs are ready.
:setvar SourceDatabase nexora
:setvar TargetDatabase nexora_ticket

SET XACT_ABORT ON;
SET QUOTED_IDENTIFIER ON;
SET ANSI_NULLS ON;
SET ANSI_PADDING ON;
SET ANSI_WARNINGS ON;
SET ARITHABORT ON;
SET CONCAT_NULL_YIELDS_NULL ON;
SET NUMERIC_ROUNDABORT OFF;
BEGIN TRY
    BEGIN TRANSACTION;
    IF EXISTS (SELECT 1 FROM [$(TargetDatabase)].dbo.incident_categories)
        OR EXISTS (SELECT 1 FROM [$(TargetDatabase)].dbo.skills)
        OR EXISTS (SELECT 1 FROM [$(TargetDatabase)].dbo.sla_policies)
        THROW 51020, 'Ticket reference destination must be empty.', 1;

    SET IDENTITY_INSERT [$(TargetDatabase)].dbo.skills ON;
    INSERT INTO [$(TargetDatabase)].dbo.skills (id, code, name, active, created_at, updated_at)
    SELECT id, code, name, active, created_at, updated_at
    FROM [$(SourceDatabase)].dbo.skills WITH (HOLDLOCK);
    SET IDENTITY_INSERT [$(TargetDatabase)].dbo.skills OFF;

    SET IDENTITY_INSERT [$(TargetDatabase)].dbo.sla_policies ON;
    INSERT INTO [$(TargetDatabase)].dbo.sla_policies
        (id, policy_name, priority, resolution_minutes, pause_waiting_requester, active, created_at, updated_at)
    SELECT id, policy_name, priority, resolution_minutes, pause_waiting_requester, active, created_at, updated_at
    FROM [$(SourceDatabase)].dbo.sla_policies WITH (HOLDLOCK);
    SET IDENTITY_INSERT [$(TargetDatabase)].dbo.sla_policies OFF;

    SET IDENTITY_INSERT [$(TargetDatabase)].dbo.incident_categories ON;
    INSERT INTO [$(TargetDatabase)].dbo.incident_categories
        (id, code, name, description, asset_policy, location_required, default_priority,
         sla_hours, active, created_by, created_at, updated_at)
    SELECT id, code, name, description, asset_policy, location_required, default_priority,
           sla_hours, active, created_by, created_at, updated_at
    FROM [$(SourceDatabase)].dbo.incident_categories WITH (HOLDLOCK);
    SET IDENTITY_INSERT [$(TargetDatabase)].dbo.incident_categories OFF;

    SET IDENTITY_INSERT [$(TargetDatabase)].dbo.category_form_versions ON;
    INSERT INTO [$(TargetDatabase)].dbo.category_form_versions
        (id, category_id, version_number, form_status, created_by, published_by,
         created_at, published_at, requires_equipment, min_attachment_count,
         default_skill_id, default_sla_policy_id, lock_version, updated_at)
    SELECT id, category_id, version_number, form_status, created_by, published_by,
           created_at, published_at, requires_equipment, min_attachment_count,
           default_skill_id, default_sla_policy_id, lock_version, updated_at
    FROM [$(SourceDatabase)].dbo.category_form_versions WITH (HOLDLOCK);
    SET IDENTITY_INSERT [$(TargetDatabase)].dbo.category_form_versions OFF;

    SET IDENTITY_INSERT [$(TargetDatabase)].dbo.field_definitions ON;
    INSERT INTO [$(TargetDatabase)].dbo.field_definitions
        (id, form_version_id, field_key, label, field_type, help_text, placeholder,
         required, display_order, validation_rules, active)
    SELECT id, form_version_id, field_key, label, field_type, help_text, placeholder,
           required, display_order, validation_rules, active
    FROM [$(SourceDatabase)].dbo.field_definitions WITH (HOLDLOCK);
    SET IDENTITY_INSERT [$(TargetDatabase)].dbo.field_definitions OFF;

    SET IDENTITY_INSERT [$(TargetDatabase)].dbo.field_options ON;
    INSERT INTO [$(TargetDatabase)].dbo.field_options
        (id, field_definition_id, option_value, option_label, display_order, active)
    SELECT id, field_definition_id, option_value, option_label, display_order, active
    FROM [$(SourceDatabase)].dbo.field_options WITH (HOLDLOCK);
    SET IDENTITY_INSERT [$(TargetDatabase)].dbo.field_options OFF;

    IF EXISTS (
        SELECT id, code, name, description, asset_policy, location_required, default_priority,
               sla_hours, active, created_by, created_at, updated_at
        FROM [$(SourceDatabase)].dbo.incident_categories
        EXCEPT
        SELECT id, code, name, description, asset_policy, location_required, default_priority,
               sla_hours, active, created_by, created_at, updated_at
        FROM [$(TargetDatabase)].dbo.incident_categories
    ) OR EXISTS (
        SELECT id, category_id, version_number, form_status, created_by, published_by,
               created_at, published_at, requires_equipment, min_attachment_count,
               default_skill_id, default_sla_policy_id, lock_version, updated_at
        FROM [$(SourceDatabase)].dbo.category_form_versions
        EXCEPT
        SELECT id, category_id, version_number, form_status, created_by, published_by,
               created_at, published_at, requires_equipment, min_attachment_count,
               default_skill_id, default_sla_policy_id, lock_version, updated_at
        FROM [$(TargetDatabase)].dbo.category_form_versions
    ) THROW 51021, 'Ticket reference parity failed.', 1;

    COMMIT TRANSACTION;
    SELECT (SELECT COUNT(*) FROM [$(TargetDatabase)].dbo.skills) AS skills,
           (SELECT COUNT(*) FROM [$(TargetDatabase)].dbo.sla_policies) AS sla,
           (SELECT COUNT(*) FROM [$(TargetDatabase)].dbo.incident_categories) AS categories,
           (SELECT COUNT(*) FROM [$(TargetDatabase)].dbo.category_form_versions) AS forms,
           (SELECT COUNT(*) FROM [$(TargetDatabase)].dbo.field_definitions) AS fields,
           (SELECT COUNT(*) FROM [$(TargetDatabase)].dbo.field_options) AS options;
END TRY
BEGIN CATCH
    IF @@TRANCOUNT > 0 ROLLBACK TRANSACTION;
    THROW;
END CATCH;
