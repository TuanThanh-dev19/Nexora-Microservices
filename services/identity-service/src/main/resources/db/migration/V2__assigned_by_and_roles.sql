ALTER TABLE dbo.user_roles
ADD assigned_by BIGINT NULL;
GO

ALTER TABLE dbo.user_roles
ADD CONSTRAINT fk_user_roles_assigned_by
    FOREIGN KEY (assigned_by) REFERENCES dbo.app_users(id);
GO

IF NOT EXISTS (SELECT 1 FROM dbo.roles WHERE code = 'REQUESTER')
    INSERT INTO dbo.roles (code, name) VALUES ('REQUESTER', N'Người báo cáo');
IF NOT EXISTS (SELECT 1 FROM dbo.roles WHERE code = 'TECHNICIAN')
    INSERT INTO dbo.roles (code, name) VALUES ('TECHNICIAN', N'Kỹ thuật viên');
IF NOT EXISTS (SELECT 1 FROM dbo.roles WHERE code = 'MANAGER')
    INSERT INTO dbo.roles (code, name) VALUES ('MANAGER', N'Quản lý vận hành');
IF NOT EXISTS (SELECT 1 FROM dbo.roles WHERE code = 'ADMIN')
    INSERT INTO dbo.roles (code, name) VALUES ('ADMIN', N'Quản trị viên');
