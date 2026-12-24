"""Compare the frozen baseline. Ticket identity repair requires a separate explicit option."""
import argparse
import hashlib
from pathlib import Path
import sys

ROOT = Path(__file__).resolve().parents[2]
sys.path[:0] = [str(ROOT / "infrastructure" / db) for db in ("mongodb", "sqlserver")]

from backup_ticket import backup, query, verify
from migrate_notifications import baseline_mongo, baseline_references, compose
from notification_cutover import reconcile
from notification_snapshot import capture, require, snapshot

OWNERS = {
    "identity": "app_users roles user_roles",
    "catalog": "locations equipment_types assets asset_status_history",
    "ticket": ("incident_categories category_form_versions field_definitions field_options skills "
               "sla_policies technician_profiles technician_skills technician_service_areas tickets "
               "ticket_field_values ticket_assignments ticket_status_history work_logs ticket_attachments "
               "ticket_feedback ticket_accuracy_reviews violation_cases violation_appeals"),
}


def compare_sql(read):
    expected = {table for group in OWNERS.values() for table in group.split()}
    require(set(read("SELECT name FROM sys.tables WHERE name <> 'flyway_schema_history'").splitlines())
            == expected, "Review changed monolith table inventory")
    results = {}
    for owner, group in OWNERS.items():
        statements = []
        for table in group.split():
            # Use the source column list in both directions, independent of column ordering.
            statements.append(f"""
                SELECT @cols = STRING_AGG(CONVERT(nvarchar(max), CASE WHEN collation_name IS NOT NULL
                    THEN 'CONVERT(varbinary(max),'+QUOTENAME(name)+')' ELSE QUOTENAME(name) END), ',')
                    WITHIN GROUP (ORDER BY column_id)
                    FROM sys.columns WHERE object_id=OBJECT_ID('dbo.{table}');
                SET @left = N'SELECT '+@cols+' FROM dbo.{table}';
                SET @right = N'SELECT '+@cols+' FROM nexora_{owner}.dbo.{table}';
                SET @stmt = N'SELECT ''{table}'', COUNT_BIG(*),
                    CASE WHEN EXISTS ('+@left+' EXCEPT '+@right+')
                      OR EXISTS ('+@right+' EXCEPT '+@left+')
                      OR COUNT_BIG(*) <> (SELECT COUNT_BIG(*) FROM nexora_{owner}.dbo.{table})
                    THEN 1 ELSE 0 END FROM dbo.{table}';
                EXEC sys.sp_executesql @stmt;
            """)
        output = read("DECLARE @cols nvarchar(max), @stmt nvarchar(max), @left nvarchar(max), "
                      "@right nvarchar(max);" + "".join(statements))
        for line in output.splitlines():
            table, count, differs = line.split()
            require(differs == "0", "Row mismatch in " + table)
            results[table] = int(count)
        print(owner, len(group.split()), "tables,", sum(results[t] for t in group.split()), "rows")
    require(set(results) == expected, "Incomplete comparison")
    sequence = read("""
        SELECT CONVERT(bigint,s.current_value), CONVERT(bigint,t.current_value)
        FROM sys.sequences s JOIN nexora_ticket.sys.sequences t ON s.name=t.name
        WHERE s.name='ticket_number_sequence' AND CONVERT(bigint,t.increment)=1
    """)
    old, new = map(int, sequence.split())
    require(new > old, "Review ticket sequence before cutover")
    print("Ticket sequence high-water marks", old, new)
    return results


def identity_gaps(read):
    gaps = {}
    for owner, group in OWNERS.items():
        tables = ",".join(f"'{table}'" for table in group.split())
        rows = read(f"""
            SELECT t.name, CONVERT(bigint,c.last_value), ISNULL(CONVERT(bigint,d.last_value),-1)
            FROM sys.tables t JOIN sys.identity_columns c ON c.object_id=t.object_id
            LEFT JOIN nexora_{owner}.sys.tables u ON t.name=u.name AND u.schema_id=1
            LEFT JOIN nexora_{owner}.sys.identity_columns d ON d.object_id=u.object_id AND d.name=c.name
            WHERE t.schema_id=1 AND t.name IN ({tables}) AND c.last_value IS NOT NULL
              AND (d.last_value IS NULL OR CONVERT(bigint,d.last_value)<CONVERT(bigint,c.last_value))
        """)
        for line in rows.splitlines():
            table, old, new = line.split()
            require(table in group.split() and owner == "ticket" and int(new) >= 0,
                    "Review uninitialized or non-Ticket identity for " + table)
            gaps[table] = int(old)
            print("IDENTITY", table, "source", old, "target", new)
    return gaps


def align_ticket(cid, gaps):
    statements = []
    for table, floor in sorted(gaps.items()):
        require(table in OWNERS["ticket"].split() and type(floor) is int and 0 < floor < 2**63 - 1,
                "Unexpected reseed input")
        statements.append(f"""
            IF NOT EXISTS (SELECT 1 FROM dbo.[{table}] WITH (TABLOCKX, HOLDLOCK))
              OR ISNULL(IDENT_INCR('dbo.{table}'),0) <> 1 OR IDENT_CURRENT('dbo.{table}') IS NULL
                THROW 51000, 'Review identity configuration', 1;
            IF IDENT_CURRENT('dbo.{table}') < {floor}
                DBCC CHECKIDENT ('dbo.{table}', RESEED, {floor}) WITH NO_INFOMSGS;
            IF ISNULL(IDENT_CURRENT('dbo.{table}'), -1) < {floor}
                THROW 51000, 'Identity still behind', 1;
        """)
    query(cid, "SET XACT_ABORT ON; SET LOCK_TIMEOUT 10000; BEGIN TRANSACTION;"
          + "".join(statements) + "COMMIT;", "nexora_ticket")


def files(read, folder):
    result = {}
    require(folder.is_dir(), "Missing attachment directory")
    for line in read("SELECT storage_key, size_bytes FROM dbo.ticket_attachments").splitlines():
        key, size = line.split()
        path = (folder / key).resolve()
        require(Path(key).name == key and path.parent == folder.resolve() and path.is_file()
                and not (folder / key).is_symlink() and path.stat().st_size == int(size),
                "Missing, unsafe or truncated attachment")
        with path.open("rb") as stream:
            result[key] = hashlib.file_digest(stream, "sha256").digest()
    return result


def compare_mongo():
    refs = baseline_references()()
    with baseline_mongo() as client:
        data = snapshot(client)
        counts = reconcile(data, refs)
        source, target = [capture(client[db], "ticket_comments") for db in ("nexora", "nexora_ticket")]
        require(source and target and source.rows == target.rows, "Comment BSON differs")
        for comment in client.nexora_ticket.ticket_comments.find({}, {"authorId": 1, "ticketId": 1}):
            require(comment["authorId"] in refs[0] and comment["ticketId"] in refs[1],
                    "Unresolved comment reference")
        print("Comments", len(source.rows), "Notification and audit", counts)
        return counts


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--offline", action="store_true", required=True, help="All writers are stopped")
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--rehearse-identity", action="store_true",
                      help="Make a COPY_ONLY backup and test IDENTITY alignment in disposable SQL Server")
    mode.add_argument("--align-ticket-identity", action="store_true",
                      help="After verified rehearsal, advance lagging counters in the local Ticket target")
    parser.add_argument("--source-files", type=Path, default=ROOT / ".data/uploads")
    parser.add_argument("--target-files", type=Path, required=True, help="Independent copy of Ticket uploads")
    args = parser.parse_args()
    require(args.source_files.resolve() != args.target_files.resolve(), "Use separate attachment directories")
    cid = compose("ps", "-q", "sqlserver")
    require(cid, "Start baseline SQL Server")

    def read(statement):
        return query(cid, "SET NOCOUNT ON; " + statement, "nexora")

    rows = compare_sql(read)
    source = files(read, args.source_files)
    require(len(source) == rows["ticket_attachments"] and files(read, args.target_files) == source,
            "Attachment key or SHA-256 mismatch")
    print("Verified attachment sizes and hashes", len(source))
    compare_mongo()
    gaps = identity_gaps(read)
    if gaps and (args.rehearse_identity or args.align_ticket_identity):
        verify(backup(), check_restored=lambda scratch: align_ticket(scratch, gaps))
        print("Verified identity floors on restored copy", len(gaps))
        require(compose("ps", "-q", "sqlserver") == cid, "Baseline container changed")
        require(identity_gaps(read) == gaps, "Baseline changed during rehearsal")
        if args.align_ticket_identity:
            require(compare_sql(read) == rows, "Data changed during rehearsal")
            align_ticket(cid, gaps)
            require(compare_sql(read) == rows, "Data changed during alignment")
            gaps = identity_gaps(read)
    if gaps:
        raise SystemExit(f"Cutover blocked: {len(gaps)} IDENTITY counters behind on the baseline target")
    print("SQL identity counters are aligned or ahead")


if __name__ == "__main__":
    main()
