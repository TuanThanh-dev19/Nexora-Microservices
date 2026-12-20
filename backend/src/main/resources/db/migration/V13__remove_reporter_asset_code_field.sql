-- Reporters identify equipment through the location/asset selector, without
-- typing its internal code again. Preserve field rows and historical answers.
UPDATE form
SET lock_version = lock_version + 1,
    updated_at = SYSUTCDATETIME()
FROM dbo.category_form_versions AS form
WHERE form.form_status IN ('DRAFT', 'PUBLISHED')
  AND EXISTS (
      SELECT 1
      FROM dbo.field_definitions AS field
      WHERE field.form_version_id = form.id
        AND field.field_key = 'asset_code'
        AND field.active = 1
  );

UPDATE field
SET active = 0,
    required = 0
FROM dbo.field_definitions AS field
JOIN dbo.category_form_versions AS form ON form.id = field.form_version_id
WHERE field.field_key = 'asset_code'
  AND form.form_status IN ('DRAFT', 'PUBLISHED');
