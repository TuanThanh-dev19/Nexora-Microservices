-- One-time copy into an empty Identity database. Re-run only after recreating
-- the destination or using a separate, reviewed delta/cutover procedure.
:setvar SourceDatabase nexora
:setvar TargetDatabase nexora_identity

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

    IF EXISTS (SELECT 1 FROM [$(TargetDatabase)].dbo.app_users)
        THROW 51000, 'Identity destination must be empty.', 1;

    IF EXISTS (
        SELECT id, code FROM [$(SourceDatabase)].dbo.roles
        EXCEPT SELECT id, code FROM [$(TargetDatabase)].dbo.roles
    ) OR EXISTS (
        SELECT id, code FROM [$(TargetDatabase)].dbo.roles
        EXCEPT SELECT id, code FROM [$(SourceDatabase)].dbo.roles
    )
        THROW 51001, 'Role IDs/codes differ; stop and reconcile before copying.', 1;

    UPDATE targetRole SET name = sourceRole.name
    FROM [$(TargetDatabase)].dbo.roles targetRole
    JOIN [$(SourceDatabase)].dbo.roles sourceRole ON sourceRole.id = targetRole.id;

    SET IDENTITY_INSERT [$(TargetDatabase)].dbo.app_users ON;
    INSERT INTO [$(TargetDatabase)].dbo.app_users
        (id, email, password_hash, full_name, status, version, created_at, updated_at)
    SELECT id, email, password_hash, full_name, status, version, created_at, updated_at
    FROM [$(SourceDatabase)].dbo.app_users WITH (HOLDLOCK);
    SET IDENTITY_INSERT [$(TargetDatabase)].dbo.app_users OFF;

    INSERT INTO [$(TargetDatabase)].dbo.user_roles
        (user_id, role_id, assigned_at, assigned_by)
    SELECT user_id, role_id, assigned_at, assigned_by
    FROM [$(SourceDatabase)].dbo.user_roles WITH (HOLDLOCK);

    IF EXISTS (
        SELECT id, email, password_hash, full_name, status, version, created_at, updated_at
        FROM [$(SourceDatabase)].dbo.app_users
        EXCEPT
        SELECT id, email, password_hash, full_name, status, version, created_at, updated_at
        FROM [$(TargetDatabase)].dbo.app_users
    ) OR EXISTS (
        SELECT user_id, role_id, assigned_at, assigned_by
        FROM [$(SourceDatabase)].dbo.user_roles
        EXCEPT
        SELECT user_id, role_id, assigned_at, assigned_by
        FROM [$(TargetDatabase)].dbo.user_roles
    )
        THROW 51002, 'Identity source/destination parity check failed.', 1;

    COMMIT TRANSACTION;
    SELECT (SELECT COUNT(*) FROM [$(TargetDatabase)].dbo.app_users) AS copied_users,
           (SELECT COUNT(*) FROM [$(TargetDatabase)].dbo.user_roles) AS copied_user_roles;
END TRY
BEGIN CATCH
    IF @@TRANCOUNT > 0 ROLLBACK TRANSACTION;
    THROW;
END CATCH;
