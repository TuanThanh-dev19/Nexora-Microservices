"""Lossless snapshots for the small, offline MSS301 MongoDB dataset."""
from dataclasses import dataclass
import gzip
from hashlib import sha256
import json
from uuid import uuid4

from bson import decode_all
from bson.codec_options import CodecOptions
from bson.raw_bson import RawBSONDocument

SOURCE = "nexora"
TARGET = "nexora_notification"
INBOX = "notifications"
AUDIT = "audit_events"
QUARANTINE = "notifications_quarantine"
NAMES = {SOURCE: (INBOX, AUDIT), TARGET: (INBOX, AUDIT, QUARANTINE)}
RAW = CodecOptions(document_class=RawBSONDocument)


def require(condition, reason):
    if not condition:
        raise ValueError(reason)


@dataclass
class Collection:
    uuid: str
    indexes: dict
    rows: dict  # _id -> exact BSON bytes, in ascending _id order


def capture(db, name):
    info = next(db.list_collections(filter={"name": name}), None)
    if info is None:
        return None
    require(info["type"] == "collection" and not info["options"], "Unexpected collection options")
    collection = db.get_collection(name, codec_options=RAW)
    rows = {doc["_id"]: doc.raw for doc in collection.find().sort("_id")}
    # Normalize key tuples to ordered arrays for the JSON manifest.
    indexes = json.loads(json.dumps(db[name].index_information()))
    return Collection(info["info"]["uuid"].hex(), indexes, rows)


def snapshot(client):
    return {(db, name): capture(client[db], name) for db, names in NAMES.items() for name in names}


def create(db, name, indexes):
    collection = db.create_collection(name)
    for label, spec in indexes.items():
        if label != "_id_":
            options = {key: spec[key] for key in ("unique", "sparse") if key in spec}
            collection.create_index([tuple(pair) for pair in spec["key"]], name=label, **options)
    require(capture(db, name).indexes == indexes, "Index definition mismatch")


def insert(collection, rows):
    if rows:
        collection.insert_many([RawBSONDocument(raw) for raw in rows.values()], ordered=True)


def save_json(directory, name, value):
    payload = json.dumps(value, indent=2).encode()
    with (directory / name).open("xb") as output:
        output.write(payload)
    with (directory / (name + ".sha256")).open("x", encoding="ascii") as output:
        output.write(sha256(payload).hexdigest())


def read_json(directory, name):
    payload = (directory / name).read_bytes()
    require(sha256(payload).hexdigest() == (directory / (name + ".sha256")).read_text("ascii"),
            "Invalid manifest checksum")
    return json.loads(payload)


def save(directory, state):
    directory.mkdir(mode=0o700, parents=True, exist_ok=False)
    metadata = {}
    for (db, name), collection in state.items():
        key = f"{db}.{name}"
        metadata[key] = None
        if collection is not None:
            payload = b"".join(collection.rows.values())
            with (directory / (key + ".bson.gz")).open("xb") as archive:
                archive.write(gzip.compress(payload, mtime=0))
            metadata[key] = dict(uuid=collection.uuid, indexes=collection.indexes,
                                 count=len(collection.rows), sha256=sha256(payload).hexdigest())
    save_json(directory, "manifest.json", metadata)


def load(directory):
    metadata = read_json(directory, "manifest.json")
    state = {}
    for db, names in NAMES.items():
        for name in names:
            key = f"{db}.{name}"
            info = metadata[key]
            state[db, name] = None
            if info is not None:
                payload = gzip.decompress((directory / (key + ".bson.gz")).read_bytes())
                require(sha256(payload).hexdigest() == info["sha256"], "Invalid BSON checksum")
                rows = {doc["_id"]: doc.raw for doc in decode_all(payload, codec_options=RAW)}
                require(len(rows) == info["count"], "Invalid document count")
                state[db, name] = Collection(info["uuid"], info["indexes"], rows)
    return state


def rehearse(client, state):
    """Prove both sides restore with their own index definitions, including empty collections."""
    scratch = client["nexora_restore_" + uuid4().hex]
    require(scratch.name not in client.list_database_names(), "Restore database already exists")
    try:
        for (db, name), item in state.items():
            if item is None:
                continue
            temporary = db + "_" + name
            create(scratch, temporary, item.indexes)
            insert(scratch[temporary], item.rows)
            restored = capture(scratch, temporary)
            require(restored.rows == item.rows and restored.indexes == item.indexes,
                    "Restore rehearsal mismatch")
    finally:
        client.drop_database(scratch.name)
