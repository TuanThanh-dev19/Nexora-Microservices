"""Read-only checks of a fresh nexora-stack deployment. Run from the repository root."""
import argparse
import json
import os
from pathlib import Path
import subprocess
import sys
from urllib.error import HTTPError
from urllib.request import Request, urlopen

ROOT = Path(__file__).resolve().parents[2]
COMPOSE = ["docker", "compose", "--env-file", ".env.stack", "-f", "compose.stack.yaml"]


def command(*args, **kwargs):
    return subprocess.check_output(args, cwd=ROOT, text=True, stderr=subprocess.PIPE, timeout=90, **kwargs).strip()


def require(ok, reason):
    if not ok:
        raise RuntimeError(reason)


def api(base, path, status=200, token=None, body=None):
    headers = {"Content-Type": "application/json"}
    if body is not None:
        headers["Origin"] = base
    if token:
        headers["Authorization"] = "Bearer " + token
    req = Request(base + path, headers=headers, data=json.dumps(body).encode() if body else None)
    try:
        response = urlopen(req, timeout=25)
    except HTTPError as error:
        response = error
    with response:
        require(response.status == status, f"{path} expected {status}, got {response.status}")
        if 200 <= status < 300:
            return response.read()


def verify(check_kafka=False, compose=COMPOSE, env_file=ROOT / ".env.stack"):
    env = dict(line.split("=", 1) for line in env_file.read_text().splitlines()
               if line and not line.startswith("#"))
    env.update(os.environ)
    services = {}
    for service in ("sqlserver", "mongodb", "kafka", "gateway", "identity", "catalog",
                    "notification", "ticket", "frontend"):
        cid = command(*compose, "ps", "-q", service)
        require(cid, f"Missing {service}")
        services[service] = cid
        info = json.loads(command("docker", "inspect", cid))[0]
        require(info["State"]["Health"]["Status"] == "healthy", f"{service} unhealthy")
        ports = [binding for group in info["NetworkSettings"]["Ports"].values() for binding in group or []]
        require(len(ports) == int(service in ("frontend", "gateway"))
                and all(binding["HostIp"] == "127.0.0.1" for binding in ports), f"Unexpected ports on {service}")

    def url(service):
        return "http://" + command(*compose, "port", service, "8080")

    web = url("frontend")
    gateway = url("gateway")
    require(b'id="root"' in api(web, "/login"), "Missing SPA fallback")
    for base in (web, gateway):
        health = json.loads(api(base, "/api/v1/public/health"))
        require(health["status"] == "UP" and health["service"] == "api-gateway", "Wrong health route")
        api(base, "/api/v1/notifications", 401)
    session = json.loads(api(web, "/api/v1/auth/login", body={
        "email": env["ADMIN_BOOTSTRAP_EMAIL"], "password": env["ADMIN_BOOTSTRAP_PASSWORD"]}))
    token = session["accessToken"]
    for path in ("/auth/me", "/locations", "/categories", "/notifications/unread-count"):
        json.loads(api(web, "/api/v1" + path, token=token))
    api(gateway, "/internal/v1/users/1", 404, token)
    api(web, "/internal/v1/users/1", 404, token)
    print("Verified loopback ports, SPA, login and four services through Gateway")

    databases = ("identity", "catalog", "ticket")
    for owner in databases:
        checks = " ".join(f"IF HAS_DBACCESS('nexora_{other}') = 1 THROW 51000, 'Cross DB', 1;"
                          for other in databases if other != owner)
        command("docker", "exec", "-e", "SQLCMDPASSWORD", services["sqlserver"],
                "/opt/mssql-tools18/bin/sqlcmd", "-S", "127.0.0.1", "-C", "-b", "-U", f"nexora_{owner}_app",
                "-d", f"nexora_{owner}", "-Q", checks + " SELECT COUNT(*) FROM dbo.flyway_schema_history;",
                env=dict(os.environ, SQLCMDPASSWORD=env[owner.upper() + "_DB_PASSWORD"]))
    for owner, other in (("ticket", "notification"), ("notification", "ticket")):
        script = f"""
          const own = db.getSiblingDB('nexora_{owner}')
          if (!own.auth('nexora_{owner}_app', process.env.TEST_PASSWORD).ok) quit(1)
          own.getCollectionNames()
          let denied = false
          try {{
            const result = db.getSiblingDB('nexora_{other}').runCommand({{listCollections:1}})
            denied = result.code === 13
          }} catch (error) {{
            denied = error.code === 13
          }}
          if (!denied) quit(2)
        """
        command("docker", "exec", "-e", "TEST_PASSWORD", services["mongodb"], "mongosh", "--quiet",
                "--norc", "--eval", script, env=dict(os.environ, TEST_PASSWORD=env[owner.upper() + "_MONGO_PASSWORD"]))
    print("Verified three SQL and two MongoDB account boundaries")
    if check_kafka:
        from check_delivery_window import channels, check_window
        sys.path.insert(0, str(ROOT / "infrastructure/sqlserver"))
        from backup_ticket import query
        check_window(lambda sql: query(services["sqlserver"], sql, "nexora_ticket"),
                     services["kafka"], channels({}), bootstrap="kafka:29092")
    return services


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--kafka", action="store_true", help="Check a quiet stack with business writes paused")
    try:
        verify(parser.parse_args().kafka)
    except subprocess.CalledProcessError as failure:
        raise SystemExit(f"Container check failed with exit code {failure.returncode}") from None
