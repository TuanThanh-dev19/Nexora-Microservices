:setvar SourceDatabase nexora
:setvar TargetDatabase nexora_ticket

SET XACT_ABORT ON;
SET QUOTED_IDENTIFIER ON;
BEGIN TRY
    BEGIN TRANSACTION;
    IF EXISTS (SELECT 1 FROM [$(TargetDatabase)].dbo.technician_profiles)
        THROW 51030, 'Technician destination must be empty.', 1;

    INSERT INTO [$(TargetDatabase)].dbo.technician_profiles
        (technician_id, max_active_tickets, available, version, created_at, updated_at)
    SELECT technician_id, max_active_tickets, available, version, created_at, updated_at
    FROM [$(SourceDatabase)].dbo.technician_profiles WITH (HOLDLOCK);

    INSERT INTO [$(TargetDatabase)].dbo.technician_skills
        (technician_id, skill_id, proficiency_level, assigned_at)
    SELECT technician_id, skill_id, proficiency_level, assigned_at
    FROM [$(SourceDatabase)].dbo.technician_skills WITH (HOLDLOCK);

    INSERT INTO [$(TargetDatabase)].dbo.technician_service_areas
        (technician_id, location_id)
    SELECT technician_id, location_id
    FROM [$(SourceDatabase)].dbo.technician_service_areas WITH (HOLDLOCK);

    IF EXISTS (
        SELECT technician_id, max_active_tickets, available, version, created_at, updated_at
        FROM [$(SourceDatabase)].dbo.technician_profiles
        EXCEPT
        SELECT technician_id, max_active_tickets, available, version, created_at, updated_at
        FROM [$(TargetDatabase)].dbo.technician_profiles
    ) OR EXISTS (
        SELECT technician_id, skill_id, proficiency_level, assigned_at
        FROM [$(SourceDatabase)].dbo.technician_skills
        EXCEPT
        SELECT technician_id, skill_id, proficiency_level, assigned_at
        FROM [$(TargetDatabase)].dbo.technician_skills
    ) OR EXISTS (
        SELECT technician_id, location_id FROM [$(SourceDatabase)].dbo.technician_service_areas
        EXCEPT
        SELECT technician_id, location_id FROM [$(TargetDatabase)].dbo.technician_service_areas
    ) THROW 51031, 'Technician data parity failed.', 1;

    COMMIT TRANSACTION;
    SELECT (SELECT COUNT(*) FROM [$(TargetDatabase)].dbo.technician_profiles) AS profiles,
           (SELECT COUNT(*) FROM [$(TargetDatabase)].dbo.technician_skills) AS skills,
           (SELECT COUNT(*) FROM [$(TargetDatabase)].dbo.technician_service_areas) AS areas;
END TRY
BEGIN CATCH
    IF @@TRANCOUNT > 0 ROLLBACK TRANSACTION;
    THROW;
END CATCH;
