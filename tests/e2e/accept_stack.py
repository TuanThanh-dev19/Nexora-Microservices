"""Run the real Compose stack with disposable users, tickets and storage on free loopback ports."""
import argparse
from collections import Counter
import hashlib
import json
import os
from pathlib import Path
import secrets
import socket
import subprocess
import sys
import tempfile
import time
from urllib.request import Request, urlopen

from check_delivery_window import channels, check_window
from internal_contracts import check, verify_technicians
from run_gateway import (ROOT, docker, regression, seed, sql, verify_audit, verify_delivery,
                         verify_openapi)
from verify_stack import api, command, require, verify

sys.path.insert(0, str(ROOT / "infrastructure/docker"))
from create_env import generate

WEB = "http://127.0.0.1:5173"
ROLES = {"requester": "REQUESTER", "otherRequester": "REQUESTER", "manager": "MANAGER",
         "technician": "TECHNICIAN", "ineligibleTechnician": "TECHNICIAN"}
UPSTREAMS = {8083: "identity", 8084: "catalog", 8085: "ticket", 8086: "notification"}


def compose_args(project, env_file):
    return ["docker", "compose", "-p", project, "--env-file", str(env_file), "-f", "compose.stack.yaml"]


def contracts(services):
    def fetch(port):
        # The service ports stay private. Read from inside the service's network namespace.
        cid = services[UPSTREAMS[port]]
        return json.loads(docker("run", "--rm", "--network", "container:" + cid, "--entrypoint",
                                 "wget", "nginx:1.28-alpine", "-qO-", "-T", "45",
                                 f"http://127.0.0.1:{port}/v3/api-docs", timeout=60))
    verify_openapi(fetch)


def verify_role_changes(token, user_id, credentials):
    path = WEB + f"/api/v1/admin/users/{int(user_id)}/roles"
    headers = {"Authorization": "Bearer " + token, "Content-Type": "application/json"}
    for roles in (["TECHNICIAN", "REQUESTER"], ["TECHNICIAN"], ["TECHNICIAN"]):
        request = Request(path, headers=headers, data=json.dumps({"roles": roles}).encode(), method="PUT")
        with urlopen(request, timeout=20) as response:
            require(response.status == 200 and sorted(json.load(response)["roles"]) == sorted(roles),
                    "Unexpected role update response")
        current = json.loads(api(WEB, "/api/v1/auth/login", body=credentials))["user"]
        require(current["id"] == user_id and sorted(current["roles"]) == sorted(roles),
                "Role assignment did not survive a new login")
    print("Verified adding, retaining and reapplying technician roles")


def provision(env_file, cid, marker):
    config = dict(line.split("=", 1) for line in env_file.read_text().splitlines() if "=" in line)
    values = dict(categoryId=4, formVersionId=4, adminEmail=config["ADMIN_BOOTSTRAP_EMAIL"],
                  adminPassword=config["ADMIN_BOOTSTRAP_PASSWORD"])
    token = json.loads(api(WEB, "/api/v1/auth/login", body={
        "email": values["adminEmail"], "password": values["adminPassword"]}))["accessToken"]
    for key, role in ROLES.items():
        email = key.lower() + "@nexora.test"
        password = secrets.token_urlsafe(24) + "aA9"
        user = json.loads(api(WEB, "/api/v1/admin/users", 201, token, {
            "email": email, "password": password, "fullName": "Acceptance " + key,
            "status": "ACTIVE", "roles": [role]}))
        values[key + "Email"] = email
        values[key + "Password"] = password
        values[key + "Id"] = int(user["id"])
        if key == "ineligibleTechnician":
            verify_role_changes(token, user["id"], {"email": email, "password": password})
    location = json.loads(api(WEB, "/api/v1/admin/locations", 201, token, {
        "name": "Campus chính", "type": "CAMPUS", "code": marker}))
    values["locationId"] = int(location["id"])
    seed(cid, values, marker, compose=True)
    verify_technicians(values)
    sql(cid, f"""
        USE nexora_ticket;
        INSERT dbo.technician_service_areas(technician_id,location_id)
        VALUES ({values['technicianId']},{values['locationId']});
    """)
    return values


def browser(cid, values, marker, fixture):
    other = int(values["ineligibleTechnicianId"])
    sql(cid, f"""
        USE nexora_ticket;
        UPDATE dbo.technician_profiles SET available=1 WHERE technician_id={other};
        INSERT dbo.technician_service_areas(technician_id,location_id)
        VALUES ({other},{int(values['locationId'])});
    """)
    subprocess.run(["node", "ticket-workflow.mjs"], cwd=Path(__file__).parent, check=True, timeout=240,
                   env={**os.environ, "E2E_POSTMAN_FILE": str(fixture), "E2E_CATEGORY_CODE": marker,
                        "E2E_KAFKA": "1"})


def reconcile(services):
    cid, mongo = services["sqlserver"], services["mongodb"]
    sql(cid, """
        USE nexora_ticket;
        IF (SELECT COUNT(*) FROM dbo.tickets) <> 3
          OR (SELECT COUNT(*) FROM dbo.tickets WHERE ticket_status='CLOSED') <> 3
          OR (SELECT COUNT(*) FROM dbo.ticket_outbox) <> 6
          THROW 51000, 'Unexpected ticket or event totals', 1;
    """)
    files = sql(cid, """
        SET NOCOUNT ON;
        SELECT CONCAT('FILE:',ticket_id,'|',id,'|',original_name)
        FROM nexora_ticket.dbo.ticket_attachments;
    """)
    entries = [line.strip()[5:].split("|") for line in files.splitlines() if line.startswith("FILE:")]
    require(Counter(row[2] for row in entries) == {"valid.jpg": 2, "valid.png": 2},
            "Unexpected attachment inventory")
    verify_delivery(cid, mongo, 6, None, compose=True)
    verify_audit(cid, mongo, True, True, compose=True)
    check_window(lambda statement: sql(cid, "USE nexora_ticket; " + statement),
                 services["kafka"], channels({}), bootstrap="kafka:29092")
    return entries


def attachments(entries, values):
    tokens = {}
    for role in ("requester", "otherRequester"):
        tokens[role] = json.loads(api(WEB, "/api/v1/auth/login", body={
            "email": values[role + "Email"], "password": values[role + "Password"]}))["accessToken"]
    for ticket, attachment, name in entries:
        path = f"/api/v1/tickets/{int(ticket)}/attachments/{int(attachment)}/content"
        expected = (ROOT / "tests/postman/fixtures" / name).read_bytes()
        content = api(WEB, path, token=tokens["requester"])
        require(hashlib.sha256(content).digest() == hashlib.sha256(expected).digest(), "Attachment mismatch")
        api(WEB, path, 404, tokens["otherRequester"])
    print("Verified attachment hashes and ownership for", len(entries), "files")


def outages(services, values):
    session = check(8080, "/api/v1/auth/login", 200, payload={
        "email": values["requesterEmail"], "password": values["requesterPassword"]})
    headers = {"Authorization": "Bearer " + session["accessToken"]}
    paths = ("/api/v1/tickets", "/api/v1/locations", "/api/v1/notifications")
    for service in ("catalog", "identity"):
        cid = services[service]
        try:
            docker("stop", "-t", "60", cid)
            if service == "catalog":
                check(8080, paths[0], 503, headers)
                check(8080, paths[2], 200, headers)
            else:
                for path in paths:
                    check(8080, path, 503, headers)
                    check(8080, path, 401)
        finally:
            docker("start", cid)
            for _ in range(90):
                if docker("inspect", "-f", "{{.State.Health.Status}}", cid) == "healthy":
                    break
                time.sleep(2)
            else:
                raise RuntimeError(f"{service} failed to recover")
        for path in paths:
            check(8080, path, 200, headers)
        print("Verified outage and recovery for", service)


def accept(project, env_file, demo=False):
    require(project.startswith("nexora-stack-e2e-"), "Only an isolated E2E project is allowed")
    compose = compose_args(project, env_file)
    for service, port in (("frontend", 5173), ("gateway", 8080)):
        require(command(*compose, "port", service, "8080") == f"127.0.0.1:{port}", "Wrong E2E port")
    services = verify(compose=compose, env_file=env_file)
    cid = services["sqlserver"]
    sql(cid, """
        IF (SELECT COUNT(*) FROM nexora_identity.dbo.app_users) <> 1
          OR EXISTS (SELECT 1 FROM nexora_ticket.dbo.tickets)
          OR EXISTS (SELECT 1 FROM nexora_catalog.dbo.locations)
          THROW 51000, 'A fresh project is required', 1;
    """)
    contracts(services)
    marker = "E2E-" + secrets.token_hex(8)
    values = provision(env_file, cid, marker)
    fixture = env_file.with_suffix(".postman_environment.json")
    with fixture.open("x", encoding="utf-8") as stream:
        fixture.chmod(0o600)
        json.dump({"name": "Disposable E2E", "values": [
            {"key": k, "value": v, "enabled": True} for k, v in values.items()]}, stream)
    if demo:
        print("Open http://localhost:5173/login in separate browser profiles.")
        print("Temporary credentials are in", fixture)
        input("Press Enter to remove this disposable demo and its data. ")
        return
    regression(fixture)
    browser(cid, values, marker, fixture)
    outages(services, values)
    attachments(reconcile(services), values)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--demo", action="store_true", help="Pause after provisioning for a manual walkthrough")
    options = parser.parse_args()
    for port in (8080, 5173):
        with socket.socket() as probe:
            probe.bind(("127.0.0.1", port))
    project = "nexora-stack-e2e-" + secrets.token_hex(8)
    with tempfile.TemporaryDirectory() as directory:
        env_file = Path(directory) / "acceptance.env"
        generate(env_file)
        compose = compose_args(project, env_file)
        for key in dict(line.split("=", 1) for line in env_file.read_text().splitlines()):
            if key in os.environ:
                raise RuntimeError(f"Unset {key} before isolated acceptance")
        require(not docker("volume", "ls", "-q", "--filter", "name=" + project), "Existing project")
        print("Starting isolated project", project, flush=True)
        try:
            subprocess.run([*compose, "up", "-d", "--build", "--wait", "--wait-timeout", "600"],
                           cwd=ROOT, check=True)
            accept(project, env_file, options.demo)
        finally:
            # Only the throwaway project created above. Never target baseline or the developer stack.
            subprocess.run([*compose, "down", "--volumes", "--timeout", "90"], cwd=ROOT, check=True)


if __name__ == "__main__":
    main()
