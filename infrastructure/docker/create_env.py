"""Generate an independent local stack environment once, without printing credentials."""
import base64
from pathlib import Path
import secrets

ROOT = Path(__file__).resolve().parents[2]


def generate(target):
    settings = dict(ADMIN_BOOTSTRAP_EMAIL="admin@nexora.test", MONGO_USERNAME="nexora_root",
                    KAFKA_CLUSTER_ID=base64.urlsafe_b64encode(secrets.token_bytes(16)).decode().rstrip("="))
    for name in ("MSSQL_SA_PASSWORD", "IDENTITY_DB_PASSWORD", "CATALOG_DB_PASSWORD", "TICKET_DB_PASSWORD",
                 "MONGO_PASSWORD", "TICKET_MONGO_PASSWORD", "NOTIFICATION_MONGO_PASSWORD",
                 "JWT_SECRET", "INTERNAL_SERVICE_KEY", "ADMIN_BOOTSTRAP_PASSWORD"):
        settings[name] = secrets.token_urlsafe(32) + "aA9"
    with target.open("x", encoding="ascii", newline="\n") as output:
        target.chmod(0o600)
        for key, value in settings.items():
            output.write(f"{key}={value}\n")


if __name__ == "__main__":
    target = ROOT / ".env.stack"
    if target.exists():
        print("Kept existing .env.stack")
    else:
        generate(target)
        print("Created .env.stack. Keep a private copy with the volume backups.")
