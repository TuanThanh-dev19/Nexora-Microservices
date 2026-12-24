-- Run with sqlcmd after writes to the monolith are frozen and Ticket V1-V6 are applied.
-- This is a one-time snapshot into empty Ticket-owned transactional tables.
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

DECLARE @source SYSNAME = N'$(SourceDatabase)';
DECLARE @target SYSNAME = N'$(TargetDatabase)';
IF @source = @target OR DB_ID(@source) IS NULL OR DB_ID(@target) IS NULL
    THROW 51040, 'Source and target must be distinct existing databases.', 1;

DECLARE @tables TABLE (sort_order INT PRIMARY KEY, table_name SYSNAME NOT NULL);
INSERT INTO @tables VALUES
    (10, N'tickets'),
    (20, N'ticket_field_values'),
    (30, N'ticket_assignments'),
    (40, N'ticket_status_history'),
    (50, N'work_logs'),
    (60, N'ticket_attachments'),
    (70, N'ticket_feedback'),
    (80, N'ticket_accuracy_reviews'),
    (90, N'violation_cases'),
    (100, N'violation_appeals');

DECLARE @table SYSNAME, @sourceTable NVARCHAR(600), @targetTable NVARCHAR(600);
DECLARE @columns NVARCHAR(MAX), @sql NVARCHAR(MAX), @count BIGINT;
DECLARE @currentSequence BIGINT, @nextSequence BIGINT;

BEGIN TRY
    BEGIN TRANSACTION;
    DECLARE table_cursor CURSOR LOCAL FAST_FORWARD FOR
        SELECT table_name FROM @tables ORDER BY sort_order;
    OPEN table_cursor;
    FETCH NEXT FROM table_cursor INTO @table;
    WHILE @@FETCH_STATUS = 0
    BEGIN
        SET @sourceTable = QUOTENAME(@source) + N'.dbo.' + QUOTENAME(@table);
        SET @targetTable = QUOTENAME(@target) + N'.dbo.' + QUOTENAME(@table);
        SET @sql = N'IF EXISTS (SELECT 1 FROM ' + @targetTable + N')
            THROW 51041, ''Ticket destination table must be empty.'', 1;';
        EXEC sys.sp_executesql @sql;

        SET @sql = N'SELECT @out = STRING_AGG(CAST(QUOTENAME(name) AS NVARCHAR(MAX)), N'', '')
            WITHIN GROUP (ORDER BY column_id)
            FROM ' + QUOTENAME(@target) + N'.sys.columns
            WHERE object_id = OBJECT_ID(@objectName) AND is_computed = 0;';
        SET @columns = NULL;
        EXEC sys.sp_executesql @sql,
            N'@objectName NVARCHAR(600), @out NVARCHAR(MAX) OUTPUT',
            @objectName = @targetTable, @out = @columns OUTPUT;
        IF @columns IS NULL THROW 51042, 'Ticket destination table metadata is missing.', 1;

        SET @sql = N'SET IDENTITY_INSERT ' + @targetTable + N' ON;
            INSERT INTO ' + @targetTable + N' (' + @columns + N')
            SELECT ' + @columns + N' FROM ' + @sourceTable + N' WITH (HOLDLOCK);
            SET IDENTITY_INSERT ' + @targetTable + N' OFF;
            IF EXISTS (SELECT ' + @columns + N' FROM ' + @sourceTable + N'
                       EXCEPT SELECT ' + @columns + N' FROM ' + @targetTable + N')
               OR EXISTS (SELECT ' + @columns + N' FROM ' + @targetTable + N'
                          EXCEPT SELECT ' + @columns + N' FROM ' + @sourceTable + N')
                THROW 51043, ''Ticket data parity failed.'', 1;';
        EXEC sys.sp_executesql @sql;

        SET @sql = N'SELECT @out = COUNT_BIG(*) FROM ' + @targetTable + N';';
        EXEC sys.sp_executesql @sql, N'@out BIGINT OUTPUT', @out = @count OUTPUT;
        PRINT @table + N': ' + CONVERT(NVARCHAR(30), @count);
        FETCH NEXT FROM table_cursor INTO @table;
    END;
    CLOSE table_cursor;
    DEALLOCATE table_cursor;

    -- Respect SQL Server sequence cache: current_value can be ahead of the latest ticket number.
    SET @sql = N'SELECT @out = CAST(current_value AS BIGINT)
        FROM ' + QUOTENAME(@source) + N'.sys.sequences
        WHERE name = N''ticket_number_sequence'' AND SCHEMA_NAME(schema_id) = N''dbo'';';
    EXEC sys.sp_executesql @sql, N'@out BIGINT OUTPUT', @out = @currentSequence OUTPUT;
    IF @currentSequence IS NULL OR @currentSequence = 9223372036854775807
        THROW 51044, 'Source ticket number sequence is missing or exhausted.', 1;
    SET @nextSequence = @currentSequence + 1;
    SET @sql = N'USE ' + QUOTENAME(@target) + N'; ALTER SEQUENCE dbo.ticket_number_sequence
        RESTART WITH ' + CONVERT(NVARCHAR(30), @nextSequence) + N';';
    EXEC sys.sp_executesql @sql;

    COMMIT TRANSACTION;
    PRINT N'Ticket SQL snapshot copied and checked; now copy Mongo comments and attachment files.';
END TRY
BEGIN CATCH
    IF CURSOR_STATUS('local', 'table_cursor') >= 0 CLOSE table_cursor;
    IF CURSOR_STATUS('local', 'table_cursor') >= -1 DEALLOCATE table_cursor;
    IF @@TRANCOUNT > 0 ROLLBACK TRANSACTION;
    THROW;
END CATCH;
