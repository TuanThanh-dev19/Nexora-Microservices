-- Initial snapshot only. Destination must be empty; final cutover requires a
-- write freeze and another reviewed copy or delta migration.
:setvar SourceDatabase nexora
:setvar TargetDatabase nexora_catalog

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
    IF EXISTS (SELECT 1 FROM [$(TargetDatabase)].dbo.locations)
        OR EXISTS (SELECT 1 FROM [$(TargetDatabase)].dbo.equipment_types)
        OR EXISTS (SELECT 1 FROM [$(TargetDatabase)].dbo.assets)
        OR EXISTS (SELECT 1 FROM [$(TargetDatabase)].dbo.asset_status_history)
        THROW 51010, 'Catalog destination must be empty.', 1;

    SET IDENTITY_INSERT [$(TargetDatabase)].dbo.locations ON;
    INSERT INTO [$(TargetDatabase)].dbo.locations
        (id, code, name, location_type, parent_id, description, active, created_at, updated_at)
    SELECT id, code, name, location_type, NULL, description, active, created_at, updated_at
    FROM [$(SourceDatabase)].dbo.locations WITH (HOLDLOCK);
    SET IDENTITY_INSERT [$(TargetDatabase)].dbo.locations OFF;
    UPDATE targetLocation SET parent_id = sourceLocation.parent_id
    FROM [$(TargetDatabase)].dbo.locations targetLocation
    JOIN [$(SourceDatabase)].dbo.locations sourceLocation ON sourceLocation.id = targetLocation.id;

    SET IDENTITY_INSERT [$(TargetDatabase)].dbo.equipment_types ON;
    INSERT INTO [$(TargetDatabase)].dbo.equipment_types
        (id, code, name, description, active, brand, model, created_at, updated_at)
    SELECT id, code, name, description, active, brand, model, created_at, updated_at
    FROM [$(SourceDatabase)].dbo.equipment_types WITH (HOLDLOCK);
    SET IDENTITY_INSERT [$(TargetDatabase)].dbo.equipment_types OFF;

    SET IDENTITY_INSERT [$(TargetDatabase)].dbo.assets ON;
    INSERT INTO [$(TargetDatabase)].dbo.assets
        (id, asset_code, serial_number, equipment_type_id, location_id, asset_status,
         description, purchased_at, warranty_until, version, created_at, updated_at)
    SELECT id, asset_code, serial_number, equipment_type_id, location_id, asset_status,
           description, purchased_at, warranty_until, version, created_at, updated_at
    FROM [$(SourceDatabase)].dbo.assets WITH (HOLDLOCK);
    SET IDENTITY_INSERT [$(TargetDatabase)].dbo.assets OFF;

    SET IDENTITY_INSERT [$(TargetDatabase)].dbo.asset_status_history ON;
    INSERT INTO [$(TargetDatabase)].dbo.asset_status_history
        (id, asset_id, from_status, to_status, reason, changed_by, changed_at, ticket_id)
    SELECT id, asset_id, from_status, to_status, reason, changed_by, changed_at, ticket_id
    FROM [$(SourceDatabase)].dbo.asset_status_history WITH (HOLDLOCK);
    SET IDENTITY_INSERT [$(TargetDatabase)].dbo.asset_status_history OFF;

    IF EXISTS (
        SELECT id, code, name, location_type, parent_id, description, active, created_at, updated_at
        FROM [$(SourceDatabase)].dbo.locations
        EXCEPT
        SELECT id, code, name, location_type, parent_id, description, active, created_at, updated_at
        FROM [$(TargetDatabase)].dbo.locations
    ) OR EXISTS (
        SELECT id, code, name, description, active, brand, model, created_at, updated_at
        FROM [$(SourceDatabase)].dbo.equipment_types
        EXCEPT
        SELECT id, code, name, description, active, brand, model, created_at, updated_at
        FROM [$(TargetDatabase)].dbo.equipment_types
    ) OR EXISTS (
        SELECT id, asset_code, serial_number, equipment_type_id, location_id, asset_status,
               description, purchased_at, warranty_until, version, created_at, updated_at
        FROM [$(SourceDatabase)].dbo.assets
        EXCEPT
        SELECT id, asset_code, serial_number, equipment_type_id, location_id, asset_status,
               description, purchased_at, warranty_until, version, created_at, updated_at
        FROM [$(TargetDatabase)].dbo.assets
    ) OR EXISTS (
        SELECT id, asset_id, from_status, to_status, reason, changed_by, changed_at, ticket_id
        FROM [$(SourceDatabase)].dbo.asset_status_history
        EXCEPT
        SELECT id, asset_id, from_status, to_status, reason, changed_by, changed_at, ticket_id
        FROM [$(TargetDatabase)].dbo.asset_status_history
    ) THROW 51011, 'Catalog source/destination parity check failed.', 1;

    COMMIT TRANSACTION;
    SELECT (SELECT COUNT(*) FROM [$(TargetDatabase)].dbo.locations) AS locations,
           (SELECT COUNT(*) FROM [$(TargetDatabase)].dbo.equipment_types) AS equipment_types,
           (SELECT COUNT(*) FROM [$(TargetDatabase)].dbo.assets) AS assets,
           (SELECT COUNT(*) FROM [$(TargetDatabase)].dbo.asset_status_history) AS history_rows;
END TRY
BEGIN CATCH
    IF @@TRANCOUNT > 0 ROLLBACK TRANSACTION;
    THROW;
END CATCH;
