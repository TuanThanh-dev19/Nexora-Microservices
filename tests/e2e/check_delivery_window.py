"""Read-only MSS301 check of Ticket outboxes, Kafka offsets and dead-letter topics."""
import argparse
import json
import os
import re
import subprocess
import sys

from run_gateway import ROOT, docker

SQL = """
SET NOCOUNT ON;
IF COL_LENGTH('dbo.ticket_outbox', 'event_sequence') IS NULL
 OR OBJECT_ID('dbo.ticket_audit_outbox', 'U') IS NULL
 OR (SELECT COUNT(*) FROM dbo.flyway_schema_history WHERE success=1 AND version IN ('8','9')) <> 2
 THROW 51000, 'Ticket requires V8 and V9', 1;
SELECT CONCAT('inbox:', COUNT_BIG(*), ':', COUNT_BIG(CASE WHEN status='PUBLISHED' THEN 1 END))
 FROM dbo.ticket_outbox
UNION ALL
SELECT CONCAT('audit:', COUNT_BIG(*), ':', COUNT_BIG(CASE WHEN status='PUBLISHED' THEN 1 END))
 FROM dbo.ticket_audit_outbox;
"""


def require(ok, reason):
    if not ok:
        raise ValueError(reason)


def channels(env):
    result = {
        "inbox": (env.get("TICKET_OUTBOX_TOPIC", "nexora.ticket.events.v1"),
                  env.get("NOTIFICATION_CONSUMER_GROUP", "nexora.notification.v1"),
                  env.get("NOTIFICATION_DLT_TOPIC", "nexora.ticket.events.v1.notification.dlt")),
        "audit": (env.get("TICKET_AUDIT_TOPIC", "nexora.ticket.audit.v1"),
                  env.get("AUDIT_CONSUMER_GROUP", "nexora.notification.audit.v1"),
                  env.get("AUDIT_DLT_TOPIC", "nexora.ticket.audit.v1.dlt")),
    }
    names = [name for channel in result.values() for name in channel]
    require(len(set(names)) == 6 and all(re.fullmatch(r"[a-zA-Z0-9._-]+", n) for n in names),
            "Expected separate topics, groups and DLTs")
    return result


def outboxes(output):
    rows = re.findall(r"^(inbox|audit):(\d+):(\d+)\s*$", output, re.MULTILINE)
    require(len(rows) == 2 and {row[0] for row in rows} == {"inbox", "audit"}, "Incomplete SQL report")
    for key, total, published in rows:
        require(total == published, f"{key} has unpublished rows")
    return {key: int(total) for key, total, _ in rows}


def offsets(routes, partitions, totals, ends, groups):
    """Reject gaps, inactive groups and any DLT history before declaring a quiet window."""
    topics = {name: {} for source, _, dlt in routes.values() for name in (source, dlt)}
    for line in ends.splitlines():
        topic, partition, end = line.strip().split(":")
        require(topic in topics and int(partition) not in topics[topic] and int(end) >= 0, "Invalid topic report")
        topics[topic][int(partition)] = int(end)
    require(partitions > 0 and all(set(rows) == set(range(partitions)) for rows in topics.values()),
            "Missing topic or unexpected partition count")
    positions = {}
    for line in groups.splitlines():
        fields = line.split()
        if not fields or fields[0] == "GROUP":
            continue
        require(len(fields) >= 9, "Incomplete group report")
        group, topic, partition, offset, end, lag, member = fields[:7]
        key = (group, topic, int(partition))
        require(key not in positions and member != "-", "Duplicate partition or inactive consumer")
        positions[key] = (offset, end, lag)

    for name, (source, group, dlt) in routes.items():
        require(not any(topics[dlt].values()), f"{name} DLT needs review")
        require(sum(topics[source].values()) >= totals[name], f"{name} topic behind published outbox")
        for partition, end in topics[source].items():
            position = positions.pop((group, source, partition), None)
            # A never-written partition may have no committed offset yet.
            require(position == (str(end), str(end), "0") or (end == 0 and position == ("-", "0", "-")),
                    f"{name} partition {partition} has lag or missing offsets")
    require(not positions, "Unexpected group assignment")
    return topics


def check_window(query, broker, routes, partitions=3, bootstrap="127.0.0.1:29092"):
    def kafka(command, *args):
        return docker("exec", broker, command, "--bootstrap-server", bootstrap, *args,
                      stderr=subprocess.PIPE, timeout=45)

    def sample():
        totals = outboxes(query(SQL))
        require(broker, "No broker specified. Kafka lag and DLT are unverified")
        pattern = "|".join(re.escape(n) for source, _, dlt in routes.values() for n in (source, dlt))
        ends = kafka("kafka-get-offsets", "--topic", pattern, "--time", "-1")
        groups = kafka("kafka-consumer-groups", "--describe",
                       *(arg for _, group, _ in routes.values() for arg in ("--group", group)))
        return totals, offsets(routes, partitions, totals, ends, groups)

    first = sample()
    require(first == sample() and first[0] == outboxes(query(SQL)), "Writes detected during verification")
    print("Stable published totals and end offsets, zero lag, empty DLTs", json.dumps(first, sort_keys=True))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--offline", action="store_true", required=True, help="Business writes stopped, consumers active")
    parser.add_argument("--broker", help="Local Kafka container with Confluent CLI tools")
    parser.add_argument("--bootstrap", default="127.0.0.1:29092", help="Broker address inside the container")
    parser.add_argument("--partitions", type=int, default=3)
    args = parser.parse_args()
    sys.path.insert(0, str(ROOT / "infrastructure/sqlserver"))
    from backup_ticket import query
    cid = docker("compose", "--env-file", str(ROOT / ".env"), "-p", "nexora-baseline",
                 "ps", "-q", "sqlserver", cwd=ROOT)
    require(cid, "Baseline SQL Server unavailable")
    check_window(lambda statement: query(cid, statement, "nexora_ticket"), args.broker,
                 channels(os.environ), args.partitions, args.bootstrap)


if __name__ == "__main__":
    try:
        main()
    except (ValueError, subprocess.SubprocessError, OSError) as error:
        print("HOLD", str(error) if isinstance(error, ValueError) else "Cannot verify SQL or Kafka", file=sys.stderr)
        sys.exit(1)
