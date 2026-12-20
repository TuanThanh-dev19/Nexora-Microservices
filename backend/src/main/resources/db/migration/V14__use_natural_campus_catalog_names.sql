-- Rename the local seed catalog in place so existing tickets, assignments,
-- service areas and attachments keep referencing the same records.
DECLARE @categories TABLE (
    old_code VARCHAR(50), new_code VARCHAR(50),
    name NVARCHAR(150), description NVARCHAR(500)
);
INSERT INTO @categories VALUES
    ('DEMO_HVAC', 'HVAC', N'Điều hòa', N'Điều hòa không mát, chảy nước hoặc phát tiếng ồn.'),
    ('DEMO_PROJECTOR', 'PROJECTOR', N'Máy chiếu', N'Sự cố hình ảnh, tín hiệu và đèn báo máy chiếu.'),
    ('DEMO_WATER', 'WATER', N'Cấp thoát nước', N'Rò rỉ nước, vòi hỏng hoặc đường thoát bị tắc.'),
    ('DEMO_SAFETY', 'SAFETY', N'An toàn cơ sở vật chất', N'Nguy cơ mất an toàn tại phòng học và khu vực chung.');

UPDATE category
SET code = names.new_code, name = names.name,
    description = names.description, updated_at = SYSUTCDATETIME()
FROM dbo.incident_categories AS category
JOIN @categories AS names ON category.code = names.old_code;

UPDATE dbo.locations
SET code = CASE WHEN code = 'DEMO-CAMPUS' THEN 'CAMPUS-2'
                ELSE 'C2-' + SUBSTRING(code, 6, 50) END,
    name = CASE WHEN code = 'DEMO-CAMPUS' THEN N'Campus 2' ELSE name END,
    description = CASE WHEN code = 'DEMO-CAMPUS' THEN N'Cơ sở học tập Campus 2.'
                       ELSE name + N' thuộc Campus 2.' END,
    updated_at = SYSUTCDATETIME()
WHERE code LIKE 'DEMO-%';

UPDATE dbo.locations
SET description = N'Cơ sở học tập chính.', updated_at = SYSUTCDATETIME()
WHERE code = 'CAMPUS-MAIN' AND description = N'Dữ liệu mẫu cho môi trường phát triển';

UPDATE dbo.equipment_types
SET code = SUBSTRING(code, 6, 50),
    description = name + N' phục vụ cơ sở vật chất.', updated_at = SYSUTCDATETIME()
WHERE code IN ('DEMO-WATER', 'DEMO-ELECTRIC');

UPDATE dbo.assets
SET asset_code = 'C2-' + SUBSTRING(asset_code, 6, 80),
    serial_number = 'NX-C2-' + SUBSTRING(asset_code, 6, 80),
    description = CASE asset_code
        WHEN 'DEMO-AC-SPARE' THEN N'Điều hòa dự phòng'
        WHEN 'DEMO-AC-MAINT' THEN N'Điều hòa đang bảo trì'
        WHEN 'DEMO-AC-BROKEN' THEN N'Điều hòa chờ sửa chữa'
        WHEN 'DEMO-AC-RETIRED' THEN N'Điều hòa đã thanh lý'
        ELSE REPLACE(description, N' · tài sản giả lập', N'') END,
    version = version + 1, updated_at = SYSUTCDATETIME()
WHERE asset_code LIKE 'DEMO-%';

UPDATE dbo.assets
SET serial_number = REPLACE(serial_number, '-DEMO-', '-'),
    description = REPLACE(description, N' mẫu tại ', N' tại '),
    version = version + 1, updated_at = SYSUTCDATETIME()
WHERE asset_code IN ('PRJ-A101-01', 'AC-A102-01') AND serial_number LIKE '%-DEMO-%';

-- Only accounts created by the local seed use this reserved test domain.
-- Passwords and role assignments are retained; sign-in uses @nexora.test.
UPDATE dbo.app_users
SET email = REPLACE(email, '@demo.nexora.test', '@nexora.test'),
    full_name = REPLACE(full_name, N' · Quản trị demo', N''),
    version = version + 1, updated_at = SYSUTCDATETIME()
WHERE normalized_email LIKE '%@demo.nexora.test';

UPDATE dbo.tickets
SET title = SUBSTRING(title, 11, 200),
    description = REPLACE(description,
        N'Bộ dữ liệu demo giả lập; ảnh đính kèm là sơ đồ minh họa.',
        N'Ảnh đính kèm là sơ đồ minh họa.'),
    version = version + 1, updated_at = SYSUTCDATETIME()
WHERE title LIKE '[[]DEMO-[0-9][0-9]] %';

UPDATE dbo.ticket_attachments
SET original_name = 'su-co-' + SUBSTRING(original_name, 6, 255)
WHERE original_name LIKE 'DEMO-[0-9][0-9]-%';
