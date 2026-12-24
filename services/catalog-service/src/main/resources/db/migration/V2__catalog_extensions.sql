ALTER TABLE dbo.equipment_types ADD brand NVARCHAR(100) NULL, model NVARCHAR(100) NULL;
ALTER TABLE dbo.assets ADD warranty_until DATE NULL;
CREATE UNIQUE INDEX uq_assets_serial_number ON dbo.assets (serial_number)
    WHERE serial_number IS NOT NULL;
ALTER TABLE dbo.asset_status_history ADD ticket_id BIGINT NULL;
GO
CREATE INDEX idx_asset_status_history_ticket
    ON dbo.asset_status_history (ticket_id, changed_at DESC)
    WHERE ticket_id IS NOT NULL;
