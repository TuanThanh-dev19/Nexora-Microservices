"""Offline volume backup and restore to a new, empty Compose project. Local Docker only."""
import argparse
from datetime import datetime, timezone
import hashlib
import json
from pathlib import Path
import re
import subprocess

ROOT = Path(__file__).resolve().parents[2]
VOLUMES = ("sql_data", "mongo_data", "mongo_config", "kafka_data", "uploads")
IMAGE = "mongo:8.0"


def docker(*args, **kwargs):
    return subprocess.check_output(["docker", *args], cwd=ROOT, **kwargs).decode().strip()


def digest(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def check_stopped(project):
    if docker("ps", "-q", "--filter", "label=com.docker.compose.project=" + project):
        raise RuntimeError("Stop the stack first")
    for name in VOLUMES:
        if docker("ps", "-q", "--filter", "volume=" + project + "_" + name):
            raise RuntimeError("Volume in use")


def transfer(volume, filename, restore):
    mode = "rw" if restore else "ro"
    args = ["run", "--rm", "--network", "none", "-v", f"{volume}:/store:{mode}",
            "--entrypoint", "tar"]
    if restore:
        with filename.open("rb") as source:
            docker(*args, "-i", IMAGE, "-xzp", "-C", "/store", stdin=source)
        with filename.open("rb") as source:
            docker("run", "--rm", "--network", "none", "-i", "-v", volume + ":/store:ro",
                   "--entrypoint", "tar", IMAGE, "-dz", "-C", "/store", stdin=source)
    else:
        with filename.open("xb") as output:
            subprocess.run(["docker", *args, IMAGE, "-cz", "-C", "/store", "."], stdout=output, check=True)


def backup(project):
    check_stopped(project)
    for cid in docker("ps", "-aq", "--filter", "label=com.docker.compose.project=" + project).splitlines():
        state = json.loads(docker("inspect", "-f", "{{json .State}}", cid))
        service = docker("inspect", "-f", '{{index .Config.Labels "com.docker.compose.service"}}', cid)
        if (state["OOMKilled"] or state["ExitCode"] == 137
                or (service in ("sqlserver", "mongodb") and state["ExitCode"] != 0)):
            raise RuntimeError("Forced shutdown detected. Restart, verify and stop cleanly before backup.")
    for name in VOLUMES:
        if docker("volume", "inspect", "-f", '{{index .Labels "com.docker.compose.project"}}',
                  project + "_" + name) != project:
            raise RuntimeError("Unexpected volume owner")
    folder = ROOT / ".data/backups/stack" / datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%S%fZ")
    folder.mkdir(parents=True, exist_ok=False)
    manifest = {}
    for name in VOLUMES:
        path = folder / (name + ".tar.gz")
        transfer(project + "_" + name, path, False)
        manifest[name] = digest(path)
    check_stopped(project)
    (folder / "manifest.json").write_text(json.dumps(manifest, indent=2), encoding="ascii")
    print(folder)


def restore(project, folder):
    check_stopped(project)
    if docker("ps", "-aq", "--filter", "label=com.docker.compose.project=" + project):
        raise RuntimeError("Use a fresh project name for restore")
    existing = set(docker("volume", "ls", "-q").splitlines())
    manifest = json.loads((folder / "manifest.json").read_text(encoding="ascii"))
    for name in VOLUMES:
        if project + "_" + name in existing:
            raise RuntimeError("Refusing to overwrite an existing volume")
        if digest(folder / (name + ".tar.gz")) != manifest[name]:
            raise RuntimeError("Archive checksum mismatch")
    for name in VOLUMES:
        volume = project + "_" + name
        docker("volume", "create", "--label", "com.docker.compose.project=" + project,
               "--label", "com.docker.compose.volume=" + name, volume)
        transfer(volume, folder / (name + ".tar.gz"), True)
    print("Restored volumes for", project)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--project", default="nexora-stack")
    parser.add_argument("--restore", type=Path, help="Trusted backup directory, requires a new project")
    args = parser.parse_args()
    if not re.fullmatch(r"nexora-stack(?:-[a-z0-9-]+)?", args.project):
        parser.error("Only nexora-stack projects are supported")
    if args.restore:
        restore(args.project, args.restore)
    else:
        backup(args.project)
