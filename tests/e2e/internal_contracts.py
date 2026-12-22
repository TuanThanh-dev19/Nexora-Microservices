"""Exercise the real providers, Gateway boundary and dependency failures on a test stack."""
import json
from urllib.error import HTTPError
from urllib.request import Request, urlopen


def check(port, path, status, headers=None, payload=None):
    data = None if payload is None else json.dumps(payload).encode()
    request = Request(f"http://127.0.0.1:{port}" + path, data=data,
                      headers={"Content-Type": "application/json", **(headers or {})})
    try:
        response = urlopen(request, timeout=15)
    except HTTPError as error:
        response = error
    with response:
        if response.status != status:
            raise AssertionError(f"{port} {path} expected {status}, received {response.status}")
        if status == 503:
            if response.headers.get_content_type() != "application/problem+json" or json.load(response)["status"] != 503:
                raise AssertionError("Expected dependency ProblemDetail")
        if status == 200:
            return json.load(response)


def verify_internal(key, session, location):
    auth = {"Authorization": "Bearer " + session["accessToken"]}
    service = {"X-Nexora-Service-Key": key}
    user = int(session["user"]["id"])
    users = "/internal/v1/users/resolve-batch"
    refs = "/internal/v1/references/resolve-batch"
    for port, path in ((8083, users), (8084, refs)):
        # Authorization runs before DTO validation, even when the caller has a valid JWT.
        for headers in ({}, {"X-Nexora-Service-Key": "wrong"}):
            check(port, path, 401, headers, {})
        check(port, path, 403, auth, {})
        check(port, path, 400, service, {})
        check(8080, path, 404, {**service, **auth}, {})
    for invalid in ([0], [None], list(range(1, 202))):
        check(8083, users, 400, service, {"ids": invalid})
        check(8084, refs, 400, service, {"locationIds": invalid, "assetIds": []})
    rows = check(8083, users, 200, service, {"ids": [user]})
    current = check(8083, f"/internal/v1/users/{user}", 200, service)
    if rows != [current] or current["id"] != user or current["status"] != "ACTIVE" or not current["roles"]:
        raise AssertionError("Identity batch differs from current user")
    batch = check(8084, refs, 200, service, {"locationIds": [location], "assetIds": []})
    validated = check(8084, "/internal/v1/references/validate-ticket", 200, service, {"locationId": location})
    if batch["locations"] != [validated["location"]] or validated["location"]["id"] != location or batch["assets"]:
        raise AssertionError("Catalog batch differs from validated reference")
    print("Verified internal access, batch limits and provider contracts")
    return auth


def verify_technicians(values):
    manager = check(8080, "/api/v1/auth/login", 200, payload={
        "email": values["managerEmail"], "password": values["managerPassword"]})
    headers = {"Authorization": "Bearer " + manager["accessToken"]}
    for _ in range(2):
        page = check(8080, "/api/v1/technicians", 200, headers)
        rows = {row["technicianId"]: row["available"] for row in page["content"]}
        if (rows.get(int(values["technicianId"])) is not True
                or rows.get(int(values["ineligibleTechnicianId"])) is not False):
            raise AssertionError("Missing or overwritten technician profile")
    print("Verified repeated technician listing preserves availability and creates missing profiles")


def verify_outages(auth, processes, stop, restart_catalog):
    paths = ("/api/v1/tickets", "/api/v1/locations", "/api/v1/notifications")
    for path in paths:
        check(8080, path, 200, auth)
    stop(processes[8084])
    check(8080, paths[0], 503, auth)
    check(8080, paths[2], 200, auth)
    restart_catalog()
    check(8080, paths[0], 200, auth)
    stop(processes[8083])
    for path in paths:
        check(8080, path, 503, auth)
        check(8080, path, 401)
    print("Verified Catalog outage, recovery and fail-closed Identity outage on three services")
