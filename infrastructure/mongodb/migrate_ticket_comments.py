"""Local, offline MongoDB 8 snapshot for Ticket Operations. Requires Python 3.11 and Docker."""
import argparse
from datetime import datetime, timezone
import gzip
import hashlib
import json
from pathlib import Path
import re
import secrets
import subprocess

ROOT = Path(__file__).resolve().parents[2]
ENV = ROOT / ".env"
MONGO = ["mongosh", "--quiet", "--norc", "--file", "/dev/stdin"]
AUTH = ' --username "$MONGO_INITDB_ROOT_USERNAME" --password "$MONGO_INITDB_ROOT_PASSWORD" --authenticationDatabase admin'
DATABASE = "nexora_ticket"


def execute(container, command, payload=None, **streams):
    return subprocess.run(["docker", "exec", "-i", container, *command],
                          input=payload, stderr=subprocess.PIPE, check=True,
                          **streams).stdout


def shell(container, script):
    try:
        return execute(container, MONGO, script.encode(), stdout=subprocess.PIPE).decode().strip()
    except subprocess.CalledProcessError as error:
        # Never echo the script, credentials or document bodies on failure.
        message = error.stderr.decode(errors="replace")
        for reason in ("Unresolved ticket reference", "Unresolved author reference",
                       "Target contains a different or additional document", "Unexpected index",
                       "Review additional indexes", "Source changed or copy incomplete",
                       "Unexpected application roles", "Missing source collection",
                       "Source and target must differ", "Invalid existing application login"):
            if reason in message:
                raise RuntimeError(reason) from None
        raise RuntimeError("MongoDB operation failed. Check authentication, source and indexes.") from None


def backup(container, database, directory):
    archive = directory / (database + ".archive.gz")
    command = 'mongodump --archive --gzip --db "$1" --collection ticket_comments' + AUTH
    with archive.open("xb") as output:
        execute(container, ["sh", "-c", command, "dump", database], stdout=output)
    with gzip.open(archive) as stream:
        hashlib.file_digest(stream, "sha256")  # consume through the gzip trailer and check CRC
    with archive.open("rb") as stream:
        execute(container, ["sh", "-c", "mongorestore --archive --gzip --dryRun" + AUTH],
                stdin=stream, stdout=subprocess.DEVNULL)
    with archive.open("rb") as stream:
        digest = hashlib.file_digest(stream, "sha256").hexdigest()
    archive.with_suffix(".gz.sha256").write_text(digest + "  " + archive.name + "\n", encoding="ascii")


def copy_comments(container, directory, tickets, authors, password):
    state = json.loads(shell(container, """
        db.getSiblingDB("admin").auth(process.env.MONGO_INITDB_ROOT_USERNAME,
            process.env.MONGO_INITDB_ROOT_PASSWORD)
        const from = db.getSiblingDB(process.env.MONGO_INITDB_DATABASE)
        const to = db.getSiblingDB("nexora_ticket")
        print(JSON.stringify({source: from.getName(),
            present: from.getCollectionNames().includes("ticket_comments"),
            existing: to.getCollectionNames().includes("ticket_comments")}))
    """))
    if not state["present"] or state["source"] == DATABASE or not re.fullmatch(r"[\w-]+", state["source"]):
        raise RuntimeError("Missing or invalid monolith collection")
    directory.mkdir(mode=0o700, parents=True, exist_ok=False)
    backup(container, state["source"], directory)
    if state["existing"]:
        backup(container, DATABASE, directory)
    options = {"tickets": tickets, "authors": authors, "password": password}
    script = Path(__file__).with_name("copy-ticket-comments.js").read_text(encoding="utf-8")
    return json.loads(shell(container, "const options = " + json.dumps(options) + ";\n" + script))


def manifest(container, database, table):
    # Offline ID manifests only. No runtime service receives access to another SQL database.
    command = ('/opt/mssql-tools18/bin/sqlcmd -S localhost -U sa -P "$MSSQL_SA_PASSWORD" '
               '-C -b -h -1 -W -d "$1" -Q "SET NOCOUNT ON; SELECT id FROM dbo.$2"')
    rows = execute(container, ["sh", "-c", command, "manifest", database, table],
                   stdout=subprocess.PIPE).decode().splitlines()
    return [str(int(row)) for row in rows if row.strip()]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--project", default="nexora-baseline")
    args = parser.parse_args()
    compose = ["docker", "compose", "--env-file", str(ENV), "-p", args.project]

    def lookup(*args):
        return subprocess.check_output([*compose, *args], cwd=ROOT, text=True).strip()

    mongo = lookup("ps", "-q", "mongodb")
    sql = lookup("ps", "-q", "sqlserver")
    if not mongo or not sql:
        raise RuntimeError("Start the baseline MongoDB and SQL Server containers first")
    port = int(lookup("port", "mongodb", "27017").splitlines()[0].rsplit(":", 1)[1])
    original = ENV.read_bytes()
    settings = original.decode("utf-8-sig")
    values = re.findall(r"^TICKET_MONGO_URI=([^\r\n]*)", settings, re.MULTILINE)
    prefix = "mongodb://nexora_ticket_app:"
    suffix = f"@localhost:{port}/{DATABASE}?authSource={DATABASE}"
    if len(values) > 1:
        raise RuntimeError("Duplicate TICKET_MONGO_URI in .env")
    if values and values[0]:
        match = re.fullmatch(re.escape(prefix) + r"([A-Za-z0-9_-]+)" + re.escape(suffix), values[0])
        if not match:
            raise RuntimeError("Unexpected local Ticket MongoDB URI. Check port, account and database.")
        password = match[1]
    else:
        password = secrets.token_urlsafe(32)
    tickets = manifest(sql, DATABASE, "tickets")
    authors = manifest(sql, "nexora_identity", "app_users")
    directory = ROOT / ".data/backups/ticket-comments" / datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%S%fZ")
    if not values or not values[0]:
        # Keep the generated credential recoverable if provisioning is interrupted.
        existing = shell(mongo, """
            db.getSiblingDB("admin").auth(process.env.MONGO_INITDB_ROOT_USERNAME,
                process.env.MONGO_INITDB_ROOT_PASSWORD)
            print(!!db.getSiblingDB("nexora_ticket").getUser("nexora_ticket_app"))
        """)
        if existing != "false":
            raise RuntimeError("Restore TICKET_MONGO_URI for the existing application account")
        if original != ENV.read_bytes():
            raise RuntimeError("Local .env changed during provisioning")
        line = ("TICKET_MONGO_URI=" + prefix + password + suffix).encode()
        if values:
            updated, count = re.subn(rb"(?m)^TICKET_MONGO_URI=(?=\r?$)", line, original)
            if count != 1:
                raise RuntimeError("Cannot locate empty TICKET_MONGO_URI in .env")
            ENV.write_bytes(updated)
        else:
            with ENV.open("ab") as output:
                output.write(b"\n" + line + b"\n")
    result = copy_comments(mongo, directory, tickets, authors, password)
    print("Verified backup:", directory)
    print(json.dumps(result))


if __name__ == "__main__":
    main()
