"""Run Gateway contract tests and the optional browser workflow on disposable Ticket storage."""
import argparse
from collections import Counter
import json
import os
import secrets
import shutil
import socket
import subprocess
import tempfile
import time
import urllib.request
from contextlib import ExitStack
from pathlib import Path

from internal_contracts import verify_internal, verify_outages, verify_technicians

ROOT = Path(__file__).resolve().parents[2]
POSTMAN = ROOT / "tests/postman"
ENVIRONMENT = POSTMAN / "local.postman_environment.json"
GATEWAY = "http://127.0.0.1:8080/api/v1"
SERVICES = {
    8081: "backend",
    8083: "services/identity-service",
    8084: "services/catalog-service",
    8085: "services/ticket-service",
    8086: "services/notification-service",
    8080: "services/api-gateway",
}


def docker(*args, **options):
    return subprocess.check_output(["docker", *args], text=True, encoding="utf-8", **options).strip()


def container(stack, image, port, *options, **env):
    cid = docker("run", "--rm", "-d", "-p", f"127.0.0.1::{port}", *options, image,
                 env={**os.environ, **env})
    stack.callback(docker, "stop", "-t", "3", cid)
    return cid, int(docker("port", cid, f"{port}/tcp").split(":")[-1])


def sql(cid, query):
    # sqlcmd reads the temporary container's own credential inside the container.
    return docker("exec", "-i", cid, "bash", "-c",
                  '/opt/mssql-tools18/bin/sqlcmd -S localhost -U sa -P "$MSSQL_SA_PASSWORD" -C -b -l 2 -w 4096',
                  input=query + "\nGO\n", stderr=subprocess.STDOUT)


def storage(stack):
    password = secrets.token_urlsafe(24) + "aA1!"
    cid, sql_port = container(stack, "mcr.microsoft.com/mssql/server:2022-CU26-ubuntu-22.04",
                              1433, "-e", "ACCEPT_EULA=Y", "-e", "MSSQL_SA_PASSWORD",
                              MSSQL_SA_PASSWORD=password)
    _, mongo_port = container(stack, "mongo:8.0", 27017)
    for attempt in range(60):
        try:
            sql(cid, "SELECT 1")
            break
        except subprocess.CalledProcessError:
            if attempt == 59:
                raise
            time.sleep(1)
    sql(cid, "CREATE DATABASE ticket_e2e")
    return cid, dict(
        TICKET_DB_URL=f"jdbc:sqlserver://127.0.0.1:{sql_port};databaseName=ticket_e2e;"
                      "encrypt=true;trustServerCertificate=true",
        TICKET_DB_USERNAME="sa", TICKET_DB_PASSWORD=password,
        TICKET_MONGO_URI=f"mongodb://127.0.0.1:{mongo_port}/ticket_e2e",
        TICKET_OUTBOX_ENABLED="false", TICKET_AUDIT_PUBLISHER_ENABLED="false",
        TICKET_FILE_STORAGE_ROOT=stack.enter_context(tempfile.TemporaryDirectory()),
        IDENTITY_SERVICE_URL="http://127.0.0.1:8083", CATALOG_INTERNAL_URL="http://127.0.0.1:8084",
    )


def kafka_storage(stack, ticket_env, notification_env):
    with socket.socket() as probe:
        probe.bind(("127.0.0.1", 0))
        port = probe.getsockname()[1]
    settings = dict(
        CLUSTER_ID="MkU3OEVBNTcwNTJENDM2Qk", KAFKA_NODE_ID="1", KAFKA_PROCESS_ROLES="broker,controller",
        KAFKA_LISTENERS="INTERNAL://:29092,EXTERNAL://:9092,CONTROLLER://:29093",
        KAFKA_ADVERTISED_LISTENERS=f"INTERNAL://127.0.0.1:29092,EXTERNAL://127.0.0.1:{port}",
        KAFKA_LISTENER_SECURITY_PROTOCOL_MAP="INTERNAL:PLAINTEXT,EXTERNAL:PLAINTEXT,CONTROLLER:PLAINTEXT",
        KAFKA_CONTROLLER_QUORUM_VOTERS="1@127.0.0.1:29093", KAFKA_CONTROLLER_LISTENER_NAMES="CONTROLLER",
        KAFKA_INTER_BROKER_LISTENER_NAME="INTERNAL", KAFKA_OFFSETS_TOPIC_REPLICATION_FACTOR="1",
        KAFKA_AUTO_CREATE_TOPICS_ENABLE="false", KAFKA_GROUP_INITIAL_REBALANCE_DELAY_MS="0")
    broker = docker("run", "--rm", "-d", "-p", f"127.0.0.1:{port}:9092",
                    *(arg for key in settings for arg in ("-e", key)), "confluentinc/cp-kafka:7.7.1",
                    env={**os.environ, **settings})
    stack.callback(docker, "stop", "-t", "5", broker)
    topic = "e2e.ticket.events.v1"
    audit = "e2e.ticket.audit.v1"
    for name in (topic, topic + ".dlt", audit, audit + ".dlt"):
        docker("exec", broker, "kafka-topics", "--bootstrap-server", "127.0.0.1:29092", "--create",
               "--topic", name, "--partitions", "3", "--replication-factor", "1",
               stderr=subprocess.STDOUT, timeout=90)
    common = dict(KAFKA_BOOTSTRAP_SERVERS=f"127.0.0.1:{port}", TICKET_OUTBOX_TOPIC=topic, TICKET_AUDIT_TOPIC=audit)
    ticket_env.update(common, TICKET_OUTBOX_ENABLED="true", TICKET_AUDIT_PUBLISHER_ENABLED="true",
                      TICKET_OUTBOX_POLL_MS="250")
    notification_env.update(common, NOTIFICATION_CONSUMER_ENABLED="true", NOTIFICATION_DLT_TOPIC=topic + ".dlt",
                            AUDIT_CONSUMER_ENABLED="true", AUDIT_DLT_TOPIC=audit + ".dlt", AUDIT_CONSUMER_GROUP="audit-e2e",
                            NOTIFICATION_CONSUMER_GROUP="notification-e2e")
    return broker


def notification_docs(mongo, script, compose):
    if compose:
        script = """
            const env = process.env
            if (!db.getSiblingDB("admin").auth(env.MONGO_INITDB_ROOT_USERNAME,
                env.MONGO_INITDB_ROOT_PASSWORD).ok) quit(1)
        """ + script
    return json.loads(docker("exec", "-i", mongo, "mongosh", "--quiet", "--norc", "--file", "/dev/stdin",
                             input=script))


def verify_delivery(cid, mongo, count, marker, compose=False):
    # Compare every outbox UUID, business key and recipient, excluding the synthetic route probe.
    query = f"""
        SET NOCOUNT ON;
        SELECT CONCAT('EVENT:', LOWER(CONVERT(varchar(36),event_id)), '|', event_key, '|',
            COALESCE(JSON_VALUE(payload_json,'$.technicianId'),JSON_VALUE(payload_json,'$.reporterId')))
        FROM {"nexora_ticket" if compose else "ticket_e2e"}.dbo.ticket_outbox WHERE status='PUBLISHED';
    """
    for _ in range(30):
        events = sorted(line.strip()[6:] for line in sql(cid, query).splitlines() if line.startswith("EVENT:"))
        if len(events) == count:
            break
        time.sleep(1)
    else:
        raise AssertionError(f"Published {len(events)} of {count} events")
    database = "nexora_notification" if compose else "notification_e2e"
    selector = {} if marker is None else {"eventKey": {"$ne": marker}}
    script = f"""
        const inbox = db.getSiblingDB("{database}").notifications
        const rows = inbox.find({json.dumps(selector)})
        print(JSON.stringify(rows.toArray().map(d => [d._id, d.eventKey, String(d.recipientId)].join("|"))))
    """
    for _ in range(15):
        if sorted(notification_docs(mongo, script, compose)) == events:
            print(f"Verified {count} published events and matching inbox documents")
            return
        time.sleep(1)
    raise AssertionError("Outbox and notification inbox differ")


def verify_audit(cid, mongo, kafka, browser, compose=False):
    # These fixtures issue a single result upload per ticket with result files.
    database = "nexora_ticket" if compose else "ticket_e2e"
    operations = sql(cid, f"""
        USE {database};
        SET NOCOUNT ON;
        SELECT CONCAT('OP:',ticket_id,'|',changed_by,'|',transition_action) FROM dbo.ticket_status_history
        UNION ALL SELECT CONCAT('OP:',ticket_id,'|',technician_id,'|ADD_WORK_LOG') FROM dbo.work_logs
        UNION ALL SELECT DISTINCT CONCAT('OP:',ticket_id,'|',uploaded_by,'|UPLOAD_WORK_RESULT')
          FROM dbo.ticket_attachments WHERE attachment_type='WORK_RESULT';
    """)
    expected = Counter(line[3:].strip() for line in operations.splitlines() if line.startswith("OP:"))
    if not expected or (browser and kafka and len({op.split("|")[-1] for op in expected}) != 9):
        raise AssertionError("Missing Ticket actions in the SQL fixture")
    query = f"""
        SET NOCOUNT ON;
        SELECT CAST(CONCAT('AUDIT:', LOWER(CONVERT(varchar(36),event_id)), '|', event_sequence, '|',
            DATEDIFF_BIG(millisecond,'1970-01-01',created_at), '|',status,'|',payload_json) AS varchar(4000))
        FROM {database}.dbo.ticket_audit_outbox;
    """
    for _ in range(30):
        events = [line[6:].strip().split("|", 4) for line in sql(cid, query).splitlines() if line.startswith("AUDIT:")]
        if len(events) == expected.total() and all(e[3] == ("PUBLISHED" if kafka else "PENDING") for e in events):
            break
        time.sleep(1)
    else:
        raise AssertionError(f"Audit publication mismatch for {expected.total()} actions, {len(events)} outbox rows")
    rows = [dict(json.loads(payload), _id=uid, sequence=int(seq), createdAt=int(at))
            for uid, seq, at, _, payload in events]
    if Counter(f"{r['targetId']}|{r['actorId']}|{r['action']}" for r in rows) != expected:
        raise AssertionError("Audit target, actor or action differs from business data")
    script = """
        const docs = db.getSiblingDB(database).audit_events.find().toArray()
        print(JSON.stringify(EJSON.serialize(docs.map(d => ({...d, createdAt: d.createdAt.getTime()})),
              {relaxed: true})))
    """
    for _ in range(15):
        name = "nexora_notification" if compose else "notification_e2e"
        docs = notification_docs(mongo, f'const database = "{name}"\n' + script, compose)
        if sorted(docs, key=lambda d: d["_id"]) == sorted(rows if kafka else [], key=lambda d: d["_id"]):
            print(f"Verified {len(rows)} audit rows, {len(docs)} MongoDB documents, "
                  f"{len({op.split('|')[-1] for op in expected})} distinct actions")
            return
        time.sleep(1)
    raise AssertionError(f"Audit snapshots differ between SQL ({len(rows)}) and MongoDB ({len(docs)})")


def seed(cid, values, marker, compose=False):
    category, form, other = (int(values[k]) for k in (
        "categoryId", "formVersionId", "ineligibleTechnicianId"))
    sql(cid, f"""
        USE {"nexora_ticket" if compose else "ticket_e2e"};
        SET QUOTED_IDENTIFIER ON;
        SET IDENTITY_INSERT dbo.incident_categories ON;
        INSERT dbo.incident_categories(id,code,name) VALUES ({category},'{marker}','Gateway safety');
        SET IDENTITY_INSERT dbo.incident_categories OFF;
        SET IDENTITY_INSERT dbo.category_form_versions ON;
        INSERT dbo.category_form_versions(id,category_id,version_number,form_status,published_at)
        VALUES ({form},{category},1,'PUBLISHED',SYSUTCDATETIME());
        SET IDENTITY_INSERT dbo.category_form_versions OFF;
        INSERT dbo.field_definitions(form_version_id,field_key,label,field_type,required,display_order)
        VALUES ({form},'impact_scope','Impact scope','TEXTAREA',1,1);
        INSERT dbo.technician_profiles(technician_id,available) VALUES ({other},0);
    """)


def stop(process):
    if process.poll() is None:
        process.terminate()
        try:
            process.wait(timeout=15)
        except subprocess.TimeoutExpired:
            process.kill()
            process.wait()


def start(stack, directory, command, env):
    process = subprocess.Popen(command, cwd=ROOT / directory, env={**os.environ, **env},
                               stdout=subprocess.DEVNULL, stderr=subprocess.STDOUT)
    stack.callback(stop, process)
    return process


def wait_for_services(processes):
    pending = set(processes)
    for _ in range(120):
        for port, process in processes.items():
            if process.poll() is not None:
                raise RuntimeError(f"Process for port {port} exited early")
            if port in pending:
                path = "/" if port == 5173 else "/actuator/health"
                try:
                    with urllib.request.urlopen(f"http://127.0.0.1:{port}{path}", timeout=2):
                        pending.remove(port)
                except OSError:
                    pass
        if not pending:
            return
        time.sleep(1)
    raise TimeoutError(f"Not ready: {pending}")


def launch(stack, ticket_env, browser, notification_env, key):
    gateway_env = dict(IDENTITY_SERVICE_URL="http://127.0.0.1:8083",
                       CATALOG_SERVICE_URL="http://127.0.0.1:8084",
                       TICKET_SERVICE_URL="http://127.0.0.1:8085",
                       NOTIFICATION_SERVICE_URL="http://127.0.0.1:8086",
                       MONOLITH_URL="http://127.0.0.1:8081")
    processes = {}
    def launch_service(port):
        directory = SERVICES[port]
        jar, = (ROOT / directory / "target").glob("*.jar")
        command = ["java", "-Djava.net.preferIPv4Stack=true", "-Xmx260m", "-XX:ActiveProcessorCount=2",
                   "-jar", str(jar), "--server.address=127.0.0.1", f"--server.port={port}",
                   "--app.bootstrap.admin.enabled=false", "--logging.level.root=WARN"]
        env = {8080: gateway_env, 8085: ticket_env, 8086: notification_env}.get(port, {})
        if port in (8083, 8084, 8085, 8086):
            env = dict(env, INTERNAL_SERVICE_KEY=key)
        processes[port] = start(stack, directory, command, env)

    for port in SERVICES:
        launch_service(port)
    if browser:
        processes[5173] = start(stack, "frontend", [
            "node", "node_modules/vite/bin/vite.js", "--host", "127.0.0.1", "--port", "5173", "--strictPort"
        ], dict(VITE_API_BASE_URL="/api/v1", VITE_TICKET_WORKFLOW_MOCK="false", VITE_ADMIN_USER_MOCK="false",
                VITE_DASHBOARD_MOCK="false", VITE_TECHNICIAN_MOCK="false"))
    wait_for_services(processes)
    def restart_catalog():
        launch_service(8084)
        wait_for_services({8084: processes[8084]})

    return processes, restart_catalog


def schema_ref(name):
    return {"$ref": "#/components/schemas/" + name}


def service_contract():
    """Keep the monolith snapshot immutable. Correct only known documentation defects."""
    spec = json.loads((ROOT / "tests/contracts/openapi-monolith.json").read_text(encoding="utf-8-sig"))
    schemas = spec["components"]["schemas"]
    string = {"type": "string"}
    number = {"type": "integer", "format": "int64"}

    def model(name, **properties):
        schemas[name] = {"type": "object", "properties": properties}
        return schema_ref(name)

    # Nested records from separate controllers shared a simple class name in the monolith.
    schemas["AssetStatusHistoryResponse"]["properties"]["changedBy"] = model(
        "AssetHistoryUserReference", id=number, fullName=string, email=string)
    assignment = schemas["CurrentAssignmentResponse"]["properties"]
    assignment["assignedBy"] = model("AssignmentUserSummary", id=number, fullName=string)
    assignment["technician"] = model("AssignmentTechnicianSummary", technicianId=number, fullName=string)

    paths = spec["paths"]
    image = paths["/api/v1/tickets/{ticketId}/attachments/{attachmentId}/content"]["get"]
    image["parameters"] = [p for p in image["parameters"] if p["name"] != "parameters"]
    date = {"type": "string", "format": "date"}
    summary = model("TicketReportSummaryResponse", fromDate=date, toDate=date, timeZone=string,
                    generatedAt={"type": "string", "format": "date-time"}, totalTickets=number,
                    overdueTickets=number, statusCounts={"type": "object", "additionalProperties": number})
    report = model("TicketReportResponse", summary=summary, tickets=schema_ref("PageResponseTicketSummaryResponse"))

    def response(path, status, media_type, schema, method="get"):
        paths["/api/v1/" + path][method]["responses"][status] = {"content": {media_type: {"schema": schema}}}

    response("reports/tickets", "200", "application/json", report)
    response("reports/tickets/export", "200", "text/csv", {"type": "string", "format": "binary"})
    for path in ("dashboard/summary", "reports/tickets", "reports/tickets/export"):
        response(path, "503", "application/problem+json", schema_ref("ProblemDetail"))
    for path, operations in paths.items():
        if path.startswith("/api/v1/notifications"):
            for method in operations:
                response(path.removeprefix("/api/v1/"), "503", "application/problem+json",
                         schema_ref("ProblemDetail"), method)
    return spec


def schema_references(node):
    if isinstance(node, list):
        for item in node:
            yield from schema_references(item)
    elif isinstance(node, dict):
        ref = node.get("$ref", "")
        if ref.startswith("#/components/schemas/"):
            yield ref.removeprefix("#/components/schemas/")
        for child in node.values():
            yield from schema_references(child)


def read_spec(port):
    with urllib.request.urlopen(f"http://127.0.0.1:{port}/v3/api-docs", timeout=20) as response:
        return json.load(response)


def verify_openapi(fetch=read_spec):
    baseline = service_contract()
    expected = {(path, method): op for path, methods in baseline["paths"].items()
                for method, op in methods.items() if not path.startswith("/api/v1/public/")}
    remaining = set(expected)
    for port in (8083, 8084, 8085, 8086):
        spec = fetch(port)
        if spec.get("security") != baseline.get("security"):
            raise AssertionError(f"Global security differs for {SERVICES[port]}")
        for path, methods in spec["paths"].items():
            if not path.startswith("/api/v1/"):
                continue
            for method, op in methods.items():
                key = (path, method)
                if key not in remaining:
                    raise AssertionError(f"Unexpected or duplicate operation {key}")
                remaining.remove(key)
                original = expected[key]
                for field in ("security", "parameters", "requestBody"):
                    if original.get(field) != op.get(field):
                        raise AssertionError(f"{field} differs for {key}")
                before, after = original["responses"], op["responses"]
                if before.keys() != after.keys():
                    raise AssertionError(f"Unexpected or missing status for {key}: {before.keys() ^ after.keys()}")
                for status in before:
                    for field in ("content", "headers"):
                        if before[status].get(field) != after[status].get(field):
                            raise AssertionError(f"Response {status} {field} differs for {key}")
        for name, schema in spec["components"]["schemas"].items():
            if baseline["components"]["schemas"].get(name) != schema:
                raise AssertionError(f"Schema differs for {SERVICES[port]}: {name}")
        for name in schema_references(spec):
            if name not in spec["components"]["schemas"]:
                raise AssertionError(f"Missing schema in {SERVICES[port]}: {name}")
    if remaining:
        raise AssertionError(f"Missing operations: {sorted(remaining)}")
    print(f"Verified {len(expected)} upstream OpenAPI contracts")


def verify_target(values, marker, mongo, key):
    # Refuse to submit tickets if the Gateway still points to the local monolith.
    credentials = {"email": values["requesterEmail"], "password": values["requesterPassword"]}
    login = urllib.request.Request(GATEWAY + "/auth/login", data=json.dumps(credentials).encode(),
                                   headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(login, timeout=15) as response:
        session = json.load(response)
        token = session["accessToken"]
    categories = urllib.request.Request(GATEWAY + "/categories", headers={"Authorization": "Bearer " + token})
    with urllib.request.urlopen(categories, timeout=15) as response:
        if [item["code"] for item in json.load(response)] != [marker]:
            raise RuntimeError("Gateway did not return the isolated Ticket fixture")
    # Probe the disposable Notification route before creating any tickets.
    recipient = int(session["user"]["id"])
    docker("exec", "-i", mongo, "mongosh", "--quiet", "--norc", "--file", "/dev/stdin", input=f"""
        db.getSiblingDB("notification_e2e").notifications.insertOne({{
            recipientId: NumberLong("{recipient}"), eventKey: "{marker}", type: "TICKET_RESOLVED",
            title: "Gateway notification", message: "Check the notification inbox",
            createdAt: new Date(), read: false
        }})
    """)
    inbox = urllib.request.Request(GATEWAY + "/notifications?unreadOnly=true",
                                   headers={"Authorization": "Bearer " + token})
    with urllib.request.urlopen(inbox, timeout=15) as response:
        if [doc["eventKey"] for doc in json.load(response)["content"]] != [marker]:
            raise RuntimeError("Gateway did not return the isolated Notification fixture")
    return verify_internal(key, session, int(values["locationId"]))


def regression(environment=ENVIRONMENT):
    subprocess.run([shutil.which("npx"), "--yes", "newman@6.2.1", "run",
                    "ticket-regression.postman_collection.json", "-e", str(environment),
                    "--env-var", f"baseUrl={GATEWAY}", "--no-insecure-file-read",
                    "--reporter-cli-no-console", "--color", "off"], cwd=POSTMAN, check=True, timeout=240)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--browser", action="store_true", help="Also run the Playwright ticket workflow")
    parser.add_argument("--kafka", action="store_true", help="Exercise real publication and delivery on disposable Kafka")
    options = parser.parse_args()
    values = {v["key"]: v["value"] for v in json.loads(ENVIRONMENT.read_text(encoding="utf-8-sig"))["values"]}
    ports = list(SERVICES)
    if options.browser:
        ports.append(5173)
    for port in ports:
        with socket.socket() as sock:
            sock.bind(("127.0.0.1", port))
    with ExitStack() as stack:
        cid, ticket_env = storage(stack)
        mongo, port = container(stack, "mongo:8.0", 27017)
        notification_env = dict(NOTIFICATION_MONGO_URI=f"mongodb://127.0.0.1:{port}/notification_e2e",
                                IDENTITY_SERVICE_URL="http://127.0.0.1:8083", NOTIFICATION_CONSUMER_ENABLED="false",
                                AUDIT_CONSUMER_ENABLED="false")
        if options.kafka:
            broker = kafka_storage(stack, ticket_env, notification_env)
        key = secrets.token_urlsafe(32)
        processes, restart_catalog = launch(stack, ticket_env, options.browser, notification_env, key)
        verify_openapi()
        marker = "E2E-" + secrets.token_hex(8)
        seed(cid, values, marker)
        auth = verify_target(values, marker, mongo, key)
        verify_technicians(values)
        sql(cid, f"""
            USE ticket_e2e;
            INSERT dbo.technician_service_areas(technician_id,location_id)
            VALUES ({int(values["technicianId"])},{int(values["locationId"])});
        """)
        regression()
        if options.browser:
            if options.kafka:
                # Permit browser reassignment only after the Postman ineligible-technician checks.
                other = int(values["ineligibleTechnicianId"])
                location = int(values["locationId"])
                sql(cid, f"""
                    USE ticket_e2e;
                    UPDATE dbo.technician_profiles SET available=1 WHERE technician_id={other};
                    INSERT dbo.technician_service_areas(technician_id, location_id) VALUES ({other}, {location});
                """)
            subprocess.run(["node", "ticket-workflow.mjs"], cwd=Path(__file__).parent, check=True, timeout=180,
                           env={**os.environ, "E2E_CATEGORY_CODE": marker, "E2E_KAFKA": str(int(options.kafka))})
        verify_outages(auth, processes, stop, restart_catalog)
        # Close ingress after all clients have finished. Keep publishers and consumers draining.
        stop(processes[8080])
        count = 3 if options.browser else 2
        sql(cid, f"""
            USE ticket_e2e;
            IF (SELECT COUNT(*) FROM dbo.tickets WHERE ticket_status = 'CLOSED') <> {count}
                OR (SELECT COUNT(*) FROM dbo.tickets) <> {count}
                OR (SELECT COUNT(*) FROM dbo.ticket_outbox) <> {2 * count}
                THROW 51000, 'Unexpected Ticket or outbox totals', 1;
        """)
        if options.kafka:
            verify_delivery(cid, mongo, 2 * count, marker)
        else:
            sql(cid, """
                IF EXISTS (SELECT 1 FROM ticket_e2e.dbo.ticket_outbox WHERE status <> 'PENDING')
                    THROW 51000, 'Unexpected publication while the publisher was disabled', 1;
            """)
            print(f"Verified {count} closed tickets and {2 * count} pending outbox events")
        verify_audit(cid, mongo, options.kafka, options.browser)
        if options.kafka:
            from check_delivery_window import channels, check_window
            check_window(lambda statement: sql(cid, "USE ticket_e2e; " + statement),
                         broker, channels(notification_env))


if __name__ == "__main__":
    main()
