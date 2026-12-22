"""Disposable MongoDB and offline checkpoints for the Notification route rehearsal."""
from contextlib import contextmanager
import secrets
import sys
import time

from bson import decode
from pymongo import MongoClient

from run_gateway import ROOT, container, docker

sys.path.insert(0, str(ROOT / "infrastructure" / "mongodb"))
from notification_cutover import project, reconcile
from notification_snapshot import (
    INBOX, SOURCE, TARGET, create, insert, load, rehearse, require, save, snapshot,
)


@contextmanager
def restore_clone(stack, backup):
    password = secrets.token_urlsafe(32)
    cid, port = container(stack, "mongo:8.0", 27017, "-e", "MONGO_INITDB_ROOT_USERNAME",
                          "-e", "MONGO_INITDB_ROOT_PASSWORD", MONGO_INITDB_ROOT_USERNAME="drill",
                          MONGO_INITDB_ROOT_PASSWORD=password)
    for _ in range(60):
        if docker("exec", cid, "cat", "/proc/1/comm") == "mongod":
            break
        time.sleep(1)
    with MongoClient("127.0.0.1", port, username="drill", password=password, authSource="admin",
                     directConnection=True, serverSelectionTimeoutMS=15000) as client:
        require(not {SOURCE, TARGET}.intersection(client.list_database_names()), "Expected empty storage")
        uris = {}
        for db in (SOURCE, TARGET):
            secret = secrets.token_urlsafe(32)
            client[db].command("createUser", "app", pwd=secret, roles=[{"role": "readWrite", "db": db}])
            uris[db] = f"mongodb://app:{secret}@127.0.0.1:{port}/{db}?authSource={db}"
        for (db, name), item in backup.items():
            create(client[db], name, item.indexes)
            insert(client[db][name], item.rows)
        restored = snapshot(client)
        for key, item in backup.items():
            require(restored[key].indexes == item.indexes and restored[key].rows == item.rows,
                    "Clone differs from backup")
        yield client, uris, restored


def checkpoint(client, directory):
    state = snapshot(client)
    save(directory, state)
    recovered = load(directory)
    require(recovered == state, "Invalid checkpoint")
    rehearse(client, recovered)
    require(snapshot(client) == state, "Concurrent write while backing up")
    return state


def sync_clone(client, before, directory, references, writer):
    """Only invoked on restore_clone's disposable instance with Gateway stopped."""
    frozen = checkpoint(client, directory)
    expected = project(before, frozen, references, writer)
    require(snapshot(client) == frozen, "Writer resumed")
    reads = additions = 0
    for (db, name), item in expected.items():
        old = frozen[db, name].rows
        collection = client[db][name]
        new = {key: raw for key, raw in item.rows.items() if key not in old}
        insert(collection, new)
        additions += len(new)
        for key, raw in item.rows.items():
            if key not in old or raw == old[key]:
                continue
            row = decode(raw)
            require(name == INBOX, "Unexpected update")
            result = collection.update_one(
                {"_id": key, "recipientId": row["recipientId"], "readAt": None},
                {"$set": {"readAt": row["readAt"], "read": True}})
            require(result.modified_count == 1, "First read no longer applicable")
            reads += 1
    after = snapshot(client)
    require(after == expected, "Delta verification failed")
    print(f"Verified {additions} inserts and {reads} first reads", reconcile(after, references), flush=True)
    return after
