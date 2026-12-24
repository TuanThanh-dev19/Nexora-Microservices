"""Offline Notification migration. Stop writers on both sides before using this command."""
import argparse
from datetime import datetime, timezone
from hashlib import sha256
from pathlib import Path
import subprocess
import sys

from bson.raw_bson import RawBSONDocument
from pymongo import MongoClient

from migrate_ticket_comments import ROOT, ENV, execute, manifest
from notification_snapshot import (
    SOURCE, TARGET, INBOX, AUDIT, QUARANTINE, NAMES, capture, create, insert, load, read_json,
    rehearse, require, save, save_json, snapshot,
)


def index(*fields, **options):
    return {"v": 2, "key": [[f.lstrip("-"), -1 if f.startswith("-") else 1] for f in fields], **options}


AUDIT_INDEXES = {
    "_id_": index("_id"),
    "idx_audit_target_time": index("targetType", "targetId", "-createdAt"),
    "idx_audit_actor_time": index("actorId", "-createdAt", sparse=True),
    "uq_audit_legacy_sql_id": index("legacySqlId", unique=True, sparse=True),
}
NOTIFICATION_INDEXES = {
    "_id_": index("_id"),
    "idx_notification_recipient_read_time": index("recipientId", "read", "-createdAt"),
    "idx_notification_recipient_time": index("recipientId", "-createdAt", "-_id"),
    "idx_notification_recipient_read_at": index("recipientId", "readAt", "-createdAt"),
    "uq_notification_legacy_sql_id": index("legacySqlId", unique=True, sparse=True),
    "uq_notification_event_key": index("eventKey", unique=True, sparse=True),
}
INDEXES = {
    INBOX: {**NOTIFICATION_INDEXES,
            "idx_notification_recipient_read_at": index("recipientId", "readAt", "-createdAt", "-_id")},
    QUARANTINE: NOTIFICATION_INDEXES,
    AUDIT: AUDIT_INDEXES,
}


def valid_id(value, allowed):
    return isinstance(value, int) and not isinstance(value, bool) and value in allowed


def classify(state, users, tickets):
    for name, schema in ((INBOX, NOTIFICATION_INDEXES), (AUDIT, AUDIT_INDEXES)):
        source = state[SOURCE, name]
        require(source is not None and source.indexes == schema, f"Missing source or unexpected indexes: {name}")
    isolated = []
    for raw in state[SOURCE, INBOX].rows.values():
        row = RawBSONDocument(raw)
        ticket = row.get("ticketId")
        if not valid_id(row.get("recipientId"), users) or (ticket is not None and not valid_id(ticket, tickets)):
            isolated.append(sha256(raw).hexdigest())
        require(isinstance(row.get("createdAt"), datetime), "Invalid notification timestamp")
        read_at = row.get("readAt")
        require(read_at is None or isinstance(read_at, datetime), "Invalid read timestamp")
        require(row.get("read", read_at is not None) is (read_at is not None), "Inconsistent read state")
    for raw in state[SOURCE, AUDIT].rows.values():
        row = RawBSONDocument(raw)
        actor = row.get("actorId")
        require(actor is None or valid_id(actor, users), "Unresolved audit actor")
        require(isinstance(row.get("createdAt"), datetime), "Invalid audit timestamp")
    return isolated


def split(state, isolated):
    quarantine = set(isolated)
    rows = {AUDIT: state[SOURCE, AUDIT].rows, INBOX: {}, QUARANTINE: {}}
    for key, raw in state[SOURCE, INBOX].rows.items():
        name = QUARANTINE if sha256(raw).hexdigest() in quarantine else INBOX
        rows[name][key] = raw
    require(len(rows[QUARANTINE]) == len(isolated), "Invalid quarantine manifest")
    return rows


def subset(before, after):
    require(all(after.get(key) == value for key, value in before.items()),
            "Conflict, missing document or unexpected write")


def check_target(state, rows, complete=False):
    for name in NAMES[TARGET]:
        existing = state[TARGET, name]
        if existing is not None:
            require(existing.indexes == INDEXES[name], f"Unexpected target indexes: {name}")
            subset(existing.rows, rows[name])
        if complete:
            require(existing is not None and existing.rows == rows[name], f"Incomplete copy: {name}")


def counts(rows):
    unread = sum(RawBSONDocument(raw).get("readAt") is None for raw in rows[INBOX].values())
    return {**{name: len(items) for name, items in rows.items()}, "unread": unread}


def migrate(client, references, directory=None, apply=False):
    before = snapshot(client)
    refs = references()
    if directory is not None:
        save(directory, before)
        recovered = load(directory)
        require(recovered == before, "Backup mismatch")
        rehearse(client, recovered)
    isolated = classify(before, *refs)
    rows = split(before, isolated)
    check_target(before, rows, complete=directory is None)
    if not apply:
        return counts(rows)
    require(directory is not None, "Backup required")
    require(snapshot(client) == before and references() == refs, "Source, target or SQL references changed")
    target = client[TARGET]
    # Record each new generation before inserting anything. Never replace a live document.
    save_json(directory, "apply.json", {"isolated": isolated,
                                       "manifest": sha256((directory / "manifest.json").read_bytes()).hexdigest()})
    for name in NAMES[TARGET]:
        previous = before[TARGET, name]
        if previous is None:
            create(target, name, INDEXES[name])
            previous = capture(target, name)
            save_json(directory, name + ".created.json", previous.uuid)
        insert(target[name], {k: v for k, v in rows[name].items() if k not in previous.rows})
    after = snapshot(client)
    check_target(after, rows, complete=True)
    require(all(before[SOURCE, n] == after[SOURCE, n] for n in NAMES[SOURCE])
            and refs == references(), "Source or references changed during copy")
    save_json(directory, "complete.json", counts(rows))
    return counts(rows)


def rollback(client, directory):
    before = load(directory)
    run = read_json(directory, "apply.json")
    require(run["manifest"] == sha256((directory / "manifest.json").read_bytes()).hexdigest(),
            "Wrong migration manifest")
    rows = split(before, run["isolated"])
    current = snapshot(client)
    if all(current[TARGET, n] == before[TARGET, n] for n in NAMES[TARGET]):
        return {"rollback_verified": True}
    # A completed run must still be intact. Only interrupted runs may have a partial copy.
    completed = (directory / "complete.json").exists()
    if completed:
        require(read_json(directory, "complete.json") == counts(rows), "Invalid completion receipt")
    resuming = (directory / "rollback.json").exists()
    if resuming:
        require(read_json(directory, "rollback.json") == run["manifest"], "Invalid rollback receipt")
    check_target(current, rows, complete=completed and not resuming)
    # Validate all collections before the first deletion, even for an interrupted copy.
    for name in NAMES[SOURCE]:
        require(current[SOURCE, name] is not None and current[SOURCE, name].uuid == before[SOURCE, name].uuid,
                "Different source database")
    for name in NAMES[TARGET]:
        old, now = before[TARGET, name], current[TARGET, name]
        if old is not None:
            require(now is not None and now.uuid == old.uuid, "Original collection changed")
            subset(old.rows, now.rows)
        elif now is not None:
            require(now.uuid == read_json(directory, name + ".created.json"), "Collection recreated")
    if not resuming:
        save_json(directory, "rollback.json", run["manifest"])
    for name in NAMES[TARGET]:
        old, now = before[TARGET, name], current[TARGET, name]
        if now is None:
            continue
        db = client[TARGET]
        require(capture(db, name) == now, "Concurrent target write")
        added = [key for key in now.rows if old is None or key not in old.rows]
        if added:
            result = db[name].delete_many({"_id": {"$in": added}})
            require(result.deleted_count == len(added), "Incomplete rollback")
        if old is None:
            empty = capture(db, name)
            require(empty.uuid == now.uuid and not empty.rows, "Concurrent target change")
            db.drop_collection(name)
        require(capture(db, name) == old, "Rollback verification failed")
    return {"rollback_verified": True}


def compose(*command):
    return subprocess.check_output(["docker", "compose", "--env-file", str(ENV), "-p", "nexora-baseline",
                                    *command], cwd=ROOT, text=True).strip()


def baseline_mongo():
    mongo = compose("ps", "-q", "mongodb")
    require(bool(mongo), "Start baseline MongoDB")
    port = int(compose("port", "mongodb", "27017").splitlines()[0].rsplit(":", 1)[1])

    def setting(name):
        return execute(mongo, ["printenv", "MONGO_INITDB_" + name], stdout=subprocess.PIPE).decode().rstrip("\r\n")

    require(setting("DATABASE") == SOURCE, "Unexpected source database")
    return MongoClient("127.0.0.1", port, username=setting("ROOT_USERNAME"), password=setting("ROOT_PASSWORD"),
                       authSource="admin", directConnection=True, serverSelectionTimeoutMS=5000)


def baseline_references():
    sql = compose("ps", "-q", "sqlserver")
    require(bool(sql), "Start baseline SQL Server")

    def references():
        def shared(database, table):
            return set(map(int, manifest(sql, database, table))) & set(map(int, manifest(sql, SOURCE, table)))
        return shared("nexora_identity", "app_users"), shared("nexora_ticket", "tickets")
    return references


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("mode", choices=("rehearse", "apply", "verify", "rollback"))
    parser.add_argument("--backup", type=Path, help="Original apply directory for rollback")
    parser.add_argument("--offline", action="store_true", help="Confirm that writers are stopped")
    args = parser.parse_args()
    if (args.mode == "rollback") != bool(args.backup):
        parser.error("Use --backup only with rollback, where it is required")
    if args.mode in ("apply", "rollback") and not args.offline:
        parser.error("Stop writers first and confirm with --offline")

    with baseline_mongo() as client:
        if args.mode == "rollback":
            print(rollback(client, args.backup))
            return
        references = baseline_references()
        directory = None
        if args.mode != "verify":
            stamp = datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%S%fZ")
            directory = ROOT / ".data" / "backups" / "notifications" / (args.mode + "-" + stamp)
            print("Backup:", directory, flush=True)
        print(args.mode, migrate(client, references, directory, args.mode == "apply"))


if __name__ == "__main__":
    try:
        main()
    except Exception as error:
        # Driver exceptions can contain full document bodies or connection details.
        print(type(error).__name__, str(error) if type(error) is ValueError else "Check local services and backup.",
              file=sys.stderr)
        sys.exit(1)
