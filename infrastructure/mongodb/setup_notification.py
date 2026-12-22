"""Provision only the Notification application account on the local Compose MongoDB."""
import argparse
import json
import re
import secrets
import subprocess
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
ENV = ROOT / ".env"
DATABASE = "nexora_notification"
USER = "nexora_notification_app"


def shell(container, script):
    # Keep both the URI and the root password out of command arguments and diagnostics.
    result = subprocess.run(["docker", "exec", "-i", container, "mongosh", "--quiet", "--norc",
                             "--file", "/dev/stdin"], input=script.encode(), capture_output=True)
    if result.returncode:
        raise RuntimeError("MongoDB account verification failed. Check the local credentials and database roles.")
    return result.stdout.decode().strip()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--project", default="nexora-baseline")
    args = parser.parse_args()

    def compose(*command):
        return subprocess.check_output(["docker", "compose", "--env-file", str(ENV), "-p", args.project,
                                        *command], cwd=ROOT, text=True).strip()

    container = compose("ps", "-q", "mongodb")
    if not container:
        raise RuntimeError("Start the local MongoDB container first")
    port = int(compose("port", "mongodb", "27017").splitlines()[0].rsplit(":", 1)[1])
    original = ENV.read_bytes()
    values = re.findall(rb"(?m)^NOTIFICATION_MONGO_URI=([^\r\n]*)", original)
    prefix = f"mongodb://{USER}:"
    suffix = f"@localhost:{port}/{DATABASE}?authSource={DATABASE}"
    if len(values) > 1:
        raise RuntimeError("Duplicate NOTIFICATION_MONGO_URI in .env")
    admin = """
        const admin = db.getSiblingDB('admin')
        admin.auth(process.env.MONGO_INITDB_ROOT_USERNAME, process.env.MONGO_INITDB_ROOT_PASSWORD)
        const target = db.getSiblingDB('nexora_notification')
        if (target.getName() === process.env.MONGO_INITDB_DATABASE) throw Error('Shared database')
        const user = 'nexora_notification_app'
    """
    if values and values[0]:
        match = re.fullmatch(re.escape(prefix) + r"([A-Za-z0-9_-]+)" + re.escape(suffix), values[0].decode())
        if not match:
            raise RuntimeError("Unexpected local NOTIFICATION_MONGO_URI. Existing configuration was preserved.")
        password = match[1]
    else:
        if shell(container, admin + "print(!!target.getUser(user))") != "false":
            raise RuntimeError("Restore the existing application URI before running setup")
        password = secrets.token_urlsafe(32)
        # Persist before creating the account so a retry can resume after interruption.
        if ENV.read_bytes() != original:
            raise RuntimeError(".env changed during setup")
        line = ("NOTIFICATION_MONGO_URI=" + prefix + password + suffix).encode()
        if values:
            ENV.write_bytes(re.sub(rb"(?m)^NOTIFICATION_MONGO_URI=(?=\r?$)", line, original))
        else:
            with ENV.open("ab") as output:
                output.write(b"\n" + line + b"\n")

    secret = "const pwd = " + json.dumps(password) + ";\n"
    shell(container, admin + secret + """
        if (!target.getUser(user)) {
            target.createUser({user, pwd, roles: [{role:'readWrite', db:target.getName()}]})
        }
        const roles = target.getUser(user).roles
        if (roles.length !== 1 || roles[0].role !== 'readWrite' || roles[0].db !== target.getName())
            throw Error('Unexpected privileges')
    """)
    verified = shell(container, secret + """
        const target = db.getSiblingDB('nexora_notification')
        target.auth('nexora_notification_app', pwd)
        target.notifications.findOne({}, {_id:1})
        for (const name of [process.env.MONGO_INITDB_DATABASE, 'nexora_ticket']) {
            try {
                db.getSiblingDB(name).notifications.findOne({}, {_id:1})
            } catch (error) {
                if (error.code === 13) continue
                throw error
            }
            throw Error('Expected access denied')
        }
        print('verified')
    """)
    if verified != "verified":
        raise RuntimeError("Could not verify database isolation")
    print("Verified Notification readWrite role and denial of monolith and Ticket DB access.")


if __name__ == "__main__":
    main()
