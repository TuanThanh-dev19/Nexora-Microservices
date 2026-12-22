"""Rehearse A -> B -> A with real Spring services and verified, disposable MongoDB copies."""
import argparse
from contextlib import ExitStack
from datetime import datetime, timezone
import json
from pathlib import Path
import socket
import sys
from urllib.error import HTTPError
import urllib.request
from uuid import uuid4

from bson import Int64, ObjectId

from run_gateway import ENVIRONMENT, GATEWAY, ROOT, SERVICES, sql, start, stop, wait_for_services
from verify_notification_migration import MONOLITH, ROLES, compare_session, request
from notification_drill_storage import checkpoint, restore_clone, sync_clone
from migrate_notifications import baseline_mongo, baseline_references, compose
from notification_cutover import reconcile
from notification_snapshot import INBOX, SOURCE, TARGET, load, require, snapshot

SERVICE = "http://127.0.0.1:8086"


def outboxes():
    result = sql(compose("ps", "-q", "sqlserver"), """
        USE nexora_ticket;
        SET NOCOUNT ON;
        DECLARE @version int = (SELECT MAX(TRY_CAST(version AS int)) FROM dbo.flyway_schema_history WHERE success=1);
        DECLARE @pending int = (SELECT COUNT(*) FROM dbo.ticket_outbox WHERE status<>'PUBLISHED');
        PRINT CONCAT('Flyway V', @version);
        PRINT CONCAT('Notification outstanding ', @pending);
        IF COL_LENGTH('dbo.ticket_outbox','event_sequence') IS NULL PRINT 'Missing V8 sequence';
        IF OBJECT_ID('dbo.ticket_audit_outbox','U') IS NULL PRINT 'Missing V9 audit outbox';
        ELSE EXEC('DECLARE @n int = (SELECT COUNT(*) FROM dbo.ticket_audit_outbox WHERE status<>''PUBLISHED'');
                   PRINT CONCAT(''Audit outstanding '', @n)');
    """)
    return result


def launch(stack, port, **env):
    with socket.socket() as probe:
        probe.bind(("127.0.0.1", port))
    directory = SERVICES[port]
    jar, = (ROOT / directory / "target").glob("*.jar")
    command = ["java", "-Djava.net.preferIPv4Stack=true", "-Xmx260m", "-XX:ActiveProcessorCount=2",
               "-jar", str(jar), "--server.address=127.0.0.1", f"--server.port={port}",
               "--app.bootstrap.admin.enabled=false", "--spring.flyway.enabled=false",
               "--spring.datasource.hikari.read-only=true", "--logging.level.root=WARN"]
    return start(stack, directory, command, dict(
        IDENTITY_SERVICE_URL="http://127.0.0.1:8083", MONOLITH_URL=MONOLITH, MONGO_BACKFILL_ENABLED="false",
        NOTIFICATION_CONSUMER_ENABLED="false", AUDIT_CONSUMER_ENABLED="false", **env))


def login(role, values):
    body = {"email": values[role + "Email"], "password": values[role + "Password"]}
    result = request(GATEWAY + "/auth/login", {"Content-Type": "application/json"}, json.dumps(body).encode())
    return Int64(result["user"]["id"]), {"Authorization": "Bearer " + result["accessToken"]}


def inbox(path="", headers=None, method="GET", statuses=(200,)):
    req = urllib.request.Request(GATEWAY + "/notifications" + path, headers=headers or {}, method=method)
    try:
        with urllib.request.urlopen(req, timeout=15) as response:
            require(response.status in statuses, f"Unexpected success on {method}")
            return json.load(response)
    except HTTPError as error:
        with error:
            require(error.code in statuses, f"Unexpected HTTP {error.code} on {method}")
            if error.code == 503:
                require(error.headers.get_content_type() == "application/problem+json", "Wrong error media type")
                problem = json.load(error)
                require(problem["status"] == 503 and problem["instance"] == "/api/v1/notifications" + path
                        and problem["type"] == "https://nexora.app/problems/service-unavailable",
                        "Wrong Gateway outage response")
            return error.code


def parity(sessions, expected):
    results = [compare_session(role, headers) for role, (_, headers) in sessions.items()]
    totals = tuple(map(sum, zip(*results)))
    require(totals == (expected[INBOX], expected["unread"]), "Incomplete recipient coverage")
    inbox(statuses=(401,))
    print(f"Matched {len(results)} accounts, {totals[0]} notifications, {totals[1]} unread", flush=True)


def verify_restart(sessions, values, expected):
    # Prove both session continuity and independent login after replacing the Gateway.
    parity(sessions, expected)
    for role, (recipient, _) in sessions.items():
        current, headers = login(role, values)
        require(current == recipient, "Recipient changed after Gateway restart")
        inbox("/unread-count", headers)
    print(f"Verified {len(sessions)} fresh sessions", flush=True)


def probe(client, recipient, *, paired=False):
    key = ObjectId()
    row = dict(
        _id=key, recipientId=recipient, eventKey="drill:" + uuid4().hex, type="TICKET_RESOLVED",
        title="Route probe", message="Disposable notification", createdAt=datetime.now(timezone.utc), read=False)
    client[SOURCE][INBOX].insert_one(row)
    if paired:
        client[TARGET][INBOX].insert_one(row)
    return f"/{key}/read"


def mark(path, owner, other):
    count = inbox("/unread-count", owner)["unreadCount"]
    inbox(path, None, "PATCH", (401,))
    inbox(path, other, "PATCH", (404,))
    first = inbox(path, owner, "PATCH")
    require(first["read"] and first["readAt"] and first == inbox(path, owner, "PATCH"),
            "Mark-read retry changed the result")
    require(inbox("/unread-count", owner)["unreadCount"] == count - 1, "Read count did not decrease once")
    return first


def exercise(stack, client, uris, base, refs, directory):
    values = {item["key"]: item["value"] for item in json.loads(ENVIRONMENT.read_text("utf-8-sig"))["values"]}
    processes = {
        8081: launch(stack, 8081, MONGO_URI=uris[SOURCE], SPRING_DATA_MONGODB_URI=uris[SOURCE]),
        8083: launch(stack, 8083),
        8080: launch(stack, 8080, NOTIFICATION_SERVICE_URL=MONOLITH),
    }
    wait_for_services(processes)
    print("A / monolith", flush=True)
    sessions = {role: login(role, values) for role in ROLES}
    parity(sessions, reconcile(base, refs))
    recipient, owner = sessions["requester"]
    _, other = sessions["otherRequester"]
    require(recipient in refs[0], "Missing recipient")
    require(snapshot(client) == base, "Startup or GET changed the clone")
    # Start with one matched fixture, then exercise a read and two source-only inserts.
    existing = probe(client, recipient, paired=True)
    initial = checkpoint(client, directory / "initial")
    first = mark(existing, owner, other)
    fresh = probe(client, recipient)
    outage = probe(client, recipient)
    stop(processes[8080])
    ready = sync_clone(client, initial, directory / "forward", refs, SOURCE)

    print("B / Notification Service", flush=True)
    service = launch(stack, 8086, NOTIFICATION_MONGO_URI=uris[TARGET], SPRING_DATA_MONGODB_URI=uris[TARGET])
    gateway = launch(stack, 8080, NOTIFICATION_SERVICE_URL=SERVICE)
    wait_for_services({8086: service, 8080: gateway})
    verify_restart(sessions, values, reconcile(ready, refs))
    require(inbox(existing, owner, "PATCH") == first, "Forward read lost")
    second = mark(fresh, owner, other)
    changed = snapshot(client)
    require(changed[SOURCE, INBOX] == ready[SOURCE, INBOX] and changed[TARGET, INBOX] != ready[TARGET, INBOX],
            "PATCH reached the wrong store")
    stop(service)
    errors = (503,)
    read_error = inbox(headers=owner, statuses=errors)
    write_error = inbox(outage, owner, "PATCH", errors)
    require(snapshot(client) == changed, "Outage triggered a fallback write")
    print(f"Unavailable upstream: GET {read_error}, PATCH {write_error}, no fallback", flush=True)
    stop(gateway)
    back = sync_clone(client, ready, directory / "rollback", refs, TARGET)

    print("A / monolith restored", flush=True)
    gateway = launch(stack, 8080, NOTIFICATION_SERVICE_URL=MONOLITH)
    wait_for_services({8080: gateway})
    verify_restart(sessions, values, reconcile(back, refs))
    require(inbox(fresh, owner, "PATCH") == second, "Rollback read lost")
    require(snapshot(client) == back, "Unexpected writes after rollback")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--backup", required=True, type=Path, help="MongoDB rehearsal directory")
    parser.add_argument("--offline", required=True, action="store_true", help="Confirm writers are stopped")
    args = parser.parse_args()
    backup = load(args.backup)
    references = baseline_references()
    refs = references()
    status = outboxes()
    print(status, flush=True)
    with baseline_mongo() as live:
        require(snapshot(live) == backup, "Stale backup")
        print("Verified baseline", reconcile(backup, refs), flush=True)
        stamp = datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%S%fZ")
        directory = ROOT / ".data" / "backups" / "notifications" / ("drill-" + stamp)
        print("Clone checkpoints", directory, flush=True)
        try:
            with ExitStack() as stack:
                with restore_clone(stack, backup) as (client, uris, base):
                    exercise(stack, client, uris, base, refs, directory)
        finally:
            require(snapshot(live) == backup and references() == refs and outboxes() == status,
                    "Baseline data, references or outbox status changed")
    print("Drill passed. Live cutover remains on HOLD.")


if __name__ == "__main__":
    try:
        main()
    except HTTPError as error:
        print(f"HTTP {error.code} during {'login' if error.url.endswith('/auth/login') else 'inbox checks'}",
              file=sys.stderr)
        sys.exit(1)
    except Exception as error:
        # Driver exceptions may contain credentials or document bodies.
        print(type(error).__name__, str(error) if type(error) in (AssertionError, ValueError, RuntimeError)
              else "Check prerequisites, services and checkpoints.", file=sys.stderr)
        sys.exit(1)
