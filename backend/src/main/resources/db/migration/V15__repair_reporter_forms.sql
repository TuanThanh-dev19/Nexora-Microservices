-- Location and asset are selected directly on the ticket. Keep historical
-- field rows and answers, but stop asking reporters to type them again.
UPDATE form_version
SET lock_version = lock_version + 1,
    updated_at = SYSUTCDATETIME()
FROM dbo.category_form_versions AS form_version
WHERE form_version.form_status IN ('DRAFT', 'PUBLISHED')
  AND EXISTS (
      SELECT 1 FROM dbo.field_definitions AS field
      WHERE field.form_version_id = form_version.id
        AND ((field.active = 1 AND field.field_key IN ('room_number', 'asset_code'))
             OR (field.field_key = 'occurred_at'
                 AND field.validation_rules = N'{"notInFuture":true}'))
  );

UPDATE dbo.field_definitions
SET active = 0, required = 0
WHERE active = 1 AND field_key IN ('room_number', 'asset_code')
  AND form_version_id IN (
      SELECT id FROM dbo.category_form_versions
      WHERE form_status IN ('DRAFT', 'PUBLISHED')
  );

-- The original seed used a rule that the current form contract does not
-- support. It prevents the entire published air conditioner form from loading.
UPDATE dbo.field_definitions
SET validation_rules = N'{}'
WHERE field_key = 'occurred_at'
  AND validation_rules = N'{"notInFuture":true}';
