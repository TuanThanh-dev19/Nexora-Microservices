"""Exercise backup, copy and recovery on a disposable authenticated MongoDB 8."""
from copy import deepcopy
from datetime import datetime, timezone
import gzip
import os
from pathlib import Path
import secrets
import subprocess
import tempfile
import time
import unittest
from unittest.mock import patch

from bson import Decimal128, Int64, ObjectId, decode, encode
from pymongo import MongoClient
from pymongo.errors import DuplicateKeyError

import migrate_notifications as migration
from notification_cutover import project, reconcile
from notification_snapshot import (
    SOURCE, TARGET, INBOX, QUARANTINE, AUDIT, capture, create, insert, load, snapshot,
)


class NotificationMigrationTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        password = secrets.token_urlsafe(32)
        env = dict(os.environ, MONGO_INITDB_ROOT_USERNAME="migration_test", MONGO_INITDB_ROOT_PASSWORD=password)
        container = subprocess.check_output([
            "docker", "run", "--rm", "-d", "-p", "127.0.0.1::27017",
            "-e", "MONGO_INITDB_ROOT_USERNAME", "-e", "MONGO_INITDB_ROOT_PASSWORD", "mongo:8.0"
        ], env=env, text=True).strip()
        cls.addClassCleanup(subprocess.run, ["docker", "stop", "-t", "5", container],
                            check=True, stdout=subprocess.DEVNULL)
        port = int(subprocess.check_output(["docker", "port", container, "27017"], text=True).rsplit(":", 1)[1])
        for _ in range(60):
            if subprocess.check_output(["docker", "exec", container, "cat", "/proc/1/comm"],
                                       text=True).strip() == "mongod":
                break
            time.sleep(1)
        cls.client = MongoClient("127.0.0.1", port, username="migration_test", password=password,
                                 authSource="admin", directConnection=True, serverSelectionTimeoutMS=15000)
        cls.addClassCleanup(cls.client.close)
        cls.client.admin.command("ping")

    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.directory = Path(temp.name) / "backup"
        self.source = self.client[SOURCE]
        self.target = self.client[TARGET]
        for db in (self.source, self.target):
            self.addCleanup(self.client.drop_database, db.name)
        create(self.source, INBOX, migration.NOTIFICATION_INDEXES)
        create(self.source, AUDIT, migration.AUDIT_INDEXES)
        create(self.target, INBOX, migration.INDEXES[INBOX])
        self.user = Int64(9007199254740993)
        self.refs = ({self.user}, {10})
        now = datetime.now(timezone.utc)
        common = dict(recipientId=self.user, ticketId=Int64(10), createdAt=now, message="Đã xử lý")
        self.active = dict(common, _id=ObjectId(), eventKey="evt:1", read=False)
        self.source[INBOX].insert_many([
            self.active, dict(common, _id="legacy", legacySqlId=Int64(88), readAt=now, read=True, ticketId=None),
            dict(common, _id="missing-user", recipientId=11),
            dict(common, _id="missing-ticket", ticketId=12),
            dict(common, _id="both", recipientId=11, ticketId=12),
        ])
        self.source[AUDIT].insert_many([
            dict(_id=ObjectId(), actorId=self.user, action="UPDATE", targetType="TICKET", targetId=Int64(10),
                 before={"amount": Decimal128("1.20")}, after={"items": [self.user, None, now]},
                 createdAt=now, legacySqlId=Int64(7)),
            dict(_id="system", actorId=None, action="CREATE", createdAt=now),
        ])
        self.target["unrelated"].insert_one({"_id": 1})

    def apply(self, directory=None):
        return migration.migrate(self.client, lambda: self.refs, directory or self.directory, True)

    def rollback(self):
        migration.rollback(self.client, self.directory)

    def test_forward_delta_and_first_read_failback(self):
        self.apply()
        checkpoint = snapshot(self.client)
        now = datetime.now(timezone.utc)
        self.source[INBOX].insert_many([
            dict(self.active, _id="new", eventKey="new"),
            dict(self.active, _id="orphan", recipientId=11, eventKey="orphan"),
        ])
        self.source[AUDIT].insert_one(dict(_id="more", actorId=self.user, createdAt=now))
        self.source[INBOX].update_one({"_id": self.active["_id"]}, {"$set": {"readAt": now, "read": True}})
        frozen = snapshot(self.client)
        cutover = project(checkpoint, frozen, self.refs, SOURCE)
        self.assertEqual(snapshot(self.client), frozen)
        self.assertEqual(reconcile(cutover, self.refs), {INBOX: 3, QUARANTINE: 4, AUDIT: 3, "unread": 1})
        after = deepcopy(cutover)
        rows = after[TARGET, INBOX].rows
        rows["new"] = encode(dict(decode(rows["new"]), read=True, readAt=now))
        back = project(cutover, after, self.refs, TARGET)
        self.assertEqual(back[SOURCE, INBOX].rows["new"], rows["new"])
        self.assertEqual(reconcile(back, self.refs)["unread"], 0)
        self.assertEqual(project(back, back, self.refs, TARGET), back)

    def test_cutover_refuses_unsafe_deltas(self):
        self.apply()
        base = snapshot(self.client)
        active = self.active["_id"]
        for writer, db, name, key, change in [
            (SOURCE, SOURCE, AUDIT, "system", {"action": "DELETE"}),
            (SOURCE, SOURCE, INBOX, "missing-ticket", {"ticketId": 10}),
            (SOURCE, SOURCE, INBOX, active, None),
            (SOURCE, TARGET, INBOX, active, {"message": "other writer"}),
            (TARGET, TARGET, INBOX, active, {"read": True}),
            (TARGET, TARGET, INBOX, active, {"recipientId": 11, "read": True, "readAt": datetime.now(timezone.utc)}),
            (TARGET, TARGET, INBOX, "legacy", {"read": False, "readAt": None}),
            (TARGET, TARGET, INBOX, "legacy", {"readAt": datetime(2020, 1, 1)}),
            (TARGET, TARGET, QUARANTINE, "both", None),
            (TARGET, TARGET, INBOX, "kafka", {"eventKey": "evt:2"}),
            (TARGET, TARGET, AUDIT, "kafka", {"action": "CREATE"}),
        ]:
            with self.subTest(writer=writer, db=db, name=name, key=key, change=change):
                frozen = deepcopy(base)
                rows = frozen[db, name].rows
                if change is None:
                    del rows[key]
                else:
                    original = decode(rows[key]) if key in rows else {"_id": key}
                    rows[key] = encode(dict(original, **change))
                with self.assertRaises(ValueError):
                    project(base, frozen, self.refs, writer)

    def test_cutover_refuses_id_reuse_or_different_collection(self):
        self.apply()
        base = snapshot(self.client)
        with self.assertRaises(ValueError):
            reconcile(base, ({self.user, 11}, {10, 12}))
        for field, value in [("uuid", "changed"), ("indexes", {})]:
            frozen = deepcopy(base)
            setattr(frozen[TARGET, INBOX], field, value)
            with self.assertRaises(ValueError):
                project(base, frozen, self.refs, TARGET)

    def test_roundtrip_raw_bson_partial_target_and_repeat(self):
        self.target[INBOX].insert_one(self.active)
        original = snapshot(self.client)
        expected = {INBOX: 2, QUARANTINE: 3, AUDIT: 2, "unread": 1}
        self.assertEqual(self.apply(), expected)
        self.assertEqual(load(self.directory), original)
        copied = snapshot(self.client)
        self.assertEqual(copied[TARGET, AUDIT].rows, original[SOURCE, AUDIT].rows)
        self.assertEqual(copied[TARGET, INBOX].rows | copied[TARGET, QUARANTINE].rows, original[SOURCE, INBOX].rows)
        self.assertEqual(set(copied[TARGET, INBOX].rows), {self.active["_id"], "legacy"})
        self.assertEqual(migration.migrate(self.client, lambda: self.refs), expected)
        self.assertEqual(self.apply(self.directory.parent / "second"), expected)
        self.assertEqual(snapshot(self.client), copied)
        with self.assertRaises(DuplicateKeyError):
            self.target[INBOX].insert_one({"eventKey": "evt:1"})
        with self.assertRaises(DuplicateKeyError):
            self.target[AUDIT].insert_one({"legacySqlId": 7})
        self.rollback()
        self.rollback()
        self.assertEqual(snapshot(self.client), original)
        self.assertEqual(self.target.unrelated.count_documents({}), 1)

    def test_rehearsal_empty_audit_and_absent_target(self):
        self.source[AUDIT].delete_many({})
        self.target.drop_collection(INBOX)
        original = snapshot(self.client)
        migration.migrate(self.client, lambda: self.refs, self.directory.parent / "dry")
        self.assertEqual(snapshot(self.client), original)
        self.assertEqual(self.apply()[AUDIT], 0)
        self.assertEqual(capture(self.target, AUDIT).indexes, migration.AUDIT_INDEXES)
        self.rollback()
        self.assertEqual(snapshot(self.client), original)

    def test_interrupted_write_can_be_rolled_back(self):
        original = snapshot(self.client)

        def interrupt(collection, rows):
            insert(collection, dict(list(rows.items())[:1]))
            if collection.name == AUDIT:
                raise OSError("simulated interruption")

        with patch.object(migration, "insert", interrupt), self.assertRaises(OSError):
            self.apply()
        self.rollback()
        self.assertEqual(snapshot(self.client), original)

    def test_unexpected_target_data_and_wrong_indexes_block_copy(self):
        self.target[INBOX].insert_one(dict(self.active, message="different"))
        original = snapshot(self.client)
        with self.assertRaisesRegex(ValueError, "Conflict"):
            self.apply()
        self.assertEqual(snapshot(self.client), original)
        self.target[INBOX].create_index("extra")
        with self.assertRaisesRegex(ValueError, "indexes"):
            self.apply(self.directory.parent / "retry")

    def test_bad_read_flag_unknown_actor_and_missing_source_fail_closed(self):
        self.source[INBOX].update_one({"_id": "legacy"}, {"$set": {"read": False}})
        with self.assertRaisesRegex(ValueError, "read state"):
            self.apply()
        self.source[INBOX].update_one({"_id": "legacy"}, {"$set": {"read": True}})
        self.source[AUDIT].update_one({"_id": "system"}, {"$set": {"actorId": 100}})
        with self.assertRaisesRegex(ValueError, "actor"):
            self.apply(self.directory.parent / "actor")
        self.source.drop_collection(AUDIT)
        with self.assertRaisesRegex(ValueError, "Missing source"):
            self.apply(self.directory.parent / "missing")
        self.assertEqual(self.target[INBOX].count_documents({}), 0)

    def test_changed_references_stop_copy_and_never_promote_quarantine(self):
        new_refs = ({self.user, 11}, {10, 12})
        refs = iter([self.refs, new_refs])
        with self.assertRaisesRegex(ValueError, "references changed"):
            migration.migrate(self.client, lambda: next(refs), self.directory, True)
        self.apply(self.directory.parent / "retry")
        self.refs = new_refs
        with self.assertRaisesRegex(ValueError, "Conflict"):
            self.apply(self.directory.parent / "reused")
        self.assertEqual(self.target[INBOX].count_documents({"recipientId": 11}), 0)

    def test_rollback_refuses_later_reads_or_new_events_before_any_deletion(self):
        self.apply()
        self.target[INBOX].update_one({"_id": "legacy"}, {"$unset": {"readAt": ""}})
        changed = snapshot(self.client)
        with self.assertRaisesRegex(ValueError, "Conflict"):
            self.rollback()
        self.assertEqual(snapshot(self.client), changed)
        self.target[INBOX].replace_one({"_id": "legacy"}, self.source[INBOX].find_one({"_id": "legacy"}))
        self.target[AUDIT].insert_one({"_id": "new"})
        changed = snapshot(self.client)
        with self.assertRaisesRegex(ValueError, "Conflict"):
            self.rollback()
        self.assertEqual(snapshot(self.client), changed)

    def test_rollback_refuses_recreated_collection(self):
        self.apply()
        rows = capture(self.target, QUARANTINE).rows
        self.target.drop_collection(QUARANTINE)
        create(self.target, QUARANTINE, migration.NOTIFICATION_INDEXES)
        insert(self.target[QUARANTINE], rows)
        changed = snapshot(self.client)
        with self.assertRaisesRegex(ValueError, "recreated"):
            self.rollback()
        self.assertEqual(snapshot(self.client), changed)

    def test_rollback_refuses_later_deletion(self):
        self.apply()
        self.target[AUDIT].delete_one({"_id": "system"})
        changed = snapshot(self.client)
        with self.assertRaisesRegex(ValueError, "Incomplete"):
            self.rollback()
        self.assertEqual(snapshot(self.client), changed)

    def test_corrupt_archive_or_manifest_prevents_rollback(self):
        self.apply()
        current = snapshot(self.client)
        archive = self.directory / f"{SOURCE}.{AUDIT}.bson.gz"
        archive.write_bytes(gzip.compress(b""))
        with self.assertRaisesRegex(ValueError, "BSON checksum"):
            self.rollback()
        (self.directory / "manifest.json").write_text("{}", encoding="ascii")
        with self.assertRaisesRegex(ValueError, "manifest checksum"):
            self.rollback()
        self.assertEqual(snapshot(self.client), current)


if __name__ == "__main__":
    unittest.main(verbosity=2)
