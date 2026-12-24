"""Offline backup and disposable restore check for the local Ticket SQL Server database."""
import argparse
from datetime import datetime, timezone
import hashlib
import json
import os
from pathlib import Path
import secrets
import subprocess
import sys
import time

ROOT = Path(__file__).resolve().parents[2]
IMAGE = "mcr.microsoft.com/mssql/server:2022-CU26-ubuntu-22.04"


def docker(*args, **kwargs):
    return subprocess.check_output(["docker", *args], stderr=subprocess.PIPE, **kwargs)


def query(container, statement, database="master"):
    # The isolated restore container has only loopback. Avoid resolving localhost to IPv6.
    command = ('/opt/mssql-tools18/bin/sqlcmd -S 127.0.0.1 -U sa -P "$MSSQL_SA_PASSWORD" '
               '-C -b -l 3 -W -h -1 -d "$1" -Q "$2"')
    return docker("exec", container, "sh", "-c", command, "sql", database, statement).decode().strip()


def counts(container):
    return query(container, """
        SET NOCOUNT ON;
        DECLARE @sql NVARCHAR(MAX);
        SELECT @sql=STRING_AGG(CAST('SELECT '''+REPLACE(name,'''','''''')+
            ''' AS tbl, COUNT_BIG(*) AS n FROM dbo.'+QUOTENAME(name) AS nvarchar(max)), ' UNION ALL ')
        FROM sys.tables WHERE schema_id=SCHEMA_ID('dbo');
        EXEC (@sql + ' ORDER BY tbl')
        """, "nexora_ticket")


def digest(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def backup():
    source = docker("compose", "--env-file", str(ROOT / ".env"), "-p", "nexora-baseline",
                    "ps", "-q", "sqlserver", cwd=ROOT).decode().strip()
    if not source:
        raise RuntimeError("Start the local SQL Server first")
    tag = datetime.now(timezone.utc).strftime("ticket-%Y%m%dT%H%M%S%fZ")
    folder = ROOT / ".data" / "backups" / "audit" / tag
    folder.mkdir(mode=0o700, parents=True, exist_ok=False)
    archive = folder / "nexora_ticket.bak"
    remote = f"/tmp/{tag}.bak"
    original = counts(source)
    query(source, f"""
        BACKUP DATABASE [nexora_ticket] TO DISK=N'{remote}' WITH COPY_ONLY, CHECKSUM;
        RESTORE VERIFYONLY FROM DISK=N'{remote}' WITH CHECKSUM;
        """)
    docker("cp", f"{source}:{remote}", str(archive))
    checksum = digest(archive)
    if checksum != docker("exec", source, "sha256sum", remote).decode().split()[0]:
        raise RuntimeError("The host and container backup differ")
    docker("exec", source, "rm", "--", remote)
    if counts(source) != original:
        raise RuntimeError("Table counts changed. Stop writers and repeat the backup.")
    (folder / "manifest.json").write_text(json.dumps({"counts": original, "sha256": checksum}, indent=2),
                                          encoding="utf-8")
    print("Backup:", folder, flush=True)
    return folder


def verify(folder, *, check_restored=None):
    archive = folder / "nexora_ticket.bak"
    manifest = json.loads((folder / "manifest.json").read_text(encoding="utf-8"))
    if digest(archive) != manifest["sha256"]:
        raise RuntimeError("Invalid SQL backup checksum")
    # No network, host volume, published port or caller-supplied restore target.
    env = dict(os.environ, MSSQL_SA_PASSWORD=secrets.token_urlsafe(32) + "aA1!")
    scratch = docker("run", "--rm", "-d", "--network", "none", "-e", "ACCEPT_EULA=Y",
                     "-e", "MSSQL_SA_PASSWORD", IMAGE, env=env).decode().strip()
    try:
        for attempt in range(60):
            try:
                query(scratch, "SELECT 1")
                break
            except subprocess.CalledProcessError:
                if attempt == 59:
                    raise
                time.sleep(1)
        with archive.open("rb") as stream:
            docker("exec", "-i", scratch, "sh", "-c", "cat > /tmp/restore.bak", stdin=stream)
        query(scratch, """
            RESTORE DATABASE [nexora_ticket] FROM DISK=N'/tmp/restore.bak' WITH CHECKSUM;
            DBCC CHECKDB('nexora_ticket') WITH NO_INFOMSGS;
            """)
        if check_restored is not None:
            check_restored(scratch)
        if counts(scratch) != manifest["counts"]:
            raise RuntimeError("Restored SQL table counts differ from the backup")
        print("Restore, CHECKDB and table counts verified:", len(manifest["counts"].splitlines()))
    finally:
        docker("stop", "-t", "5", scratch)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    options = parser.add_mutually_exclusive_group(required=True)
    options.add_argument("--offline", action="store_true", help="Writers stopped. Create and test a new backup.")
    options.add_argument("--verify", type=Path, help="Only verify an existing trusted backup folder")
    args = parser.parse_args()
    try:
        verify(args.verify or backup())
    except subprocess.CalledProcessError as failure:
        print(f"Docker or SQL Server failed (exit {failure.returncode}). Check container health and disk space.",
              file=sys.stderr)
        sys.exit(1)
