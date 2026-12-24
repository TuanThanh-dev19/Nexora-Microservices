"""Compare read-only inbox requests on the local monolith and the migrated Gateway route."""
from contextlib import ExitStack
import json
import socket
import urllib.request

from run_gateway import ENVIRONMENT, GATEWAY, ROOT, SERVICES, start, wait_for_services

MONOLITH = "http://127.0.0.1:8081"
ROLES = ("admin", "manager", "technician", "ineligibleTechnician", "requester", "otherRequester")


def launch(stack):
    processes = {}
    for port in (8081, 8083, 8086, 8080):
        with socket.socket() as probe:
            probe.bind(("127.0.0.1", port))
        directory = SERVICES[port]
        jar, = (ROOT / directory / "target").glob("*.jar")
        command = ["java", "-Djava.net.preferIPv4Stack=true", "-Xmx260m", "-XX:ActiveProcessorCount=2",
                   "-jar", str(jar), "--server.address=127.0.0.1", f"--server.port={port}",
                   "--app.bootstrap.admin.enabled=false", "--logging.level.root=WARN"]
        env = dict(NOTIFICATION_CONSUMER_ENABLED="false", AUDIT_CONSUMER_ENABLED="false",
                   IDENTITY_SERVICE_URL="http://127.0.0.1:8083",
                   NOTIFICATION_SERVICE_URL="http://127.0.0.1:8086", MONOLITH_URL=MONOLITH)
        processes[port] = start(stack, directory, command, env)
    wait_for_services(processes)


def request(url, headers, data=None):
    with urllib.request.urlopen(urllib.request.Request(url, data=data, headers=headers), timeout=15) as response:
        if response.status != 200:
            raise AssertionError(f"Unexpected status {response.status}")
        return json.load(response)


def compare(role, values):
    payload = {"email": values[role + "Email"], "password": values[role + "Password"]}
    login = request(GATEWAY + "/auth/login", {"Content-Type": "application/json"}, json.dumps(payload).encode())
    return compare_session(role, {"Authorization": "Bearer " + login["accessToken"]})


def compare_session(role, headers):
    def check(path):
        old = request(MONOLITH + "/api/v1/notifications" + path, headers)
        new = request(GATEWAY + "/notifications" + path, headers)
        if old != new:
            raise AssertionError(f"Different response for {role} on notifications{path}")
        return new

    page = check("?size=100")
    unread = check("?unreadOnly=true&size=100")
    count = check("/unread-count")["unreadCount"]
    if unread["totalElements"] != count or any(item["read"] for item in unread["content"]):
        raise AssertionError(f"Inconsistent unread count for {role}")
    check("?page=0&size=1")
    check("?page=1&size=1")
    for number in range(1, page["totalPages"]):
        check(f"?page={number}&size=100")
    return page["totalElements"], count


def main():
    values = {item["key"]: item["value"] for item in json.loads(ENVIRONMENT.read_text("utf-8-sig"))["values"]}
    with ExitStack() as stack:
        launch(stack)
        results = [compare(role, values) for role in ROLES]
        print(f"Matched {len(results)} accounts, {sum(n for n, _ in results)} notifications, "
              f"{sum(n for _, n in results)} unread")


if __name__ == "__main__":
    main()
