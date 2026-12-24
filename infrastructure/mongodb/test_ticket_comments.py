"""Run against a disposable, isolated MongoDB 8 instance, never the local baseline."""
import json
import os
from pathlib import Path
import secrets
import subprocess
import tempfile
import time
import unittest

from migrate_ticket_comments import AUTH, copy_comments, execute, shell


class TicketCommentMigrationTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.password = secrets.token_urlsafe(32)
        env = dict(os.environ, MONGO_INITDB_ROOT_USERNAME="migration_test",
                   MONGO_INITDB_ROOT_PASSWORD=secrets.token_urlsafe(32),
                   MONGO_INITDB_DATABASE="monolith")
        self.container = subprocess.check_output([
            "docker", "run", "--rm", "-d", "--network", "none",
            "-e", "MONGO_INITDB_ROOT_USERNAME", "-e", "MONGO_INITDB_ROOT_PASSWORD",
            "-e", "MONGO_INITDB_DATABASE", "mongo:8.0"], env=env, text=True).strip()
        self.addCleanup(subprocess.run, ["docker", "stop", "-t", "5", self.container],
                        check=True, stdout=subprocess.DEVNULL)
        for _ in range(60):
            if subprocess.check_output(["docker", "exec", self.container, "cat", "/proc/1/comm"],
                                       text=True).strip() == "mongod":
                break
            time.sleep(1)
        self.admin("""
            source.createIndex({ticketId: 1, createdAt: 1}, {name: "idx_comment_ticket_time"})
            source.createIndex({legacySqlId: 1}, {name: "uq_comment_legacy_sql_id", sparse: true, unique: true})
            const record = {ticketId: NumberLong("10"), authorId: NumberLong("9007199254740993"),
                createdAt: ISODate("2026-10-06T08:00:00Z"), visibility: "INTERNAL", body: "Nội bộ"}
            source.insertMany([
                {...record, _id: "legacy", legacySqlId: NumberLong("42"), editedAt: new Date(),
                    _class: "com.nexora.ticket.comment.document.TicketCommentDocument"},
                {...record, _id: new ObjectId(), visibility: "PUBLIC", body: "Public"},
                {...record, _id: new ObjectId(), extra: {keep: true}}
            ])
            db.getSiblingDB("monolith").notifications.insertOne({eventKey: "untouched"})
        """)

    def admin(self, code):
        return shell(self.container, """
            db.getSiblingDB("admin").auth(process.env.MONGO_INITDB_ROOT_USERNAME,
                process.env.MONGO_INITDB_ROOT_PASSWORD)
            const source = db.getSiblingDB("monolith").ticket_comments
            const target = db.getSiblingDB("nexora_ticket").ticket_comments
        """ + code)

    def migrate(self, name, tickets=("10",), authors=("9007199254740993",)):
        return copy_comments(self.container, self.root / name, tickets, authors, self.password)

    def test_snapshot_retry_restore_permissions_and_conflicts(self):
        for key in ("tickets", "authors"):
            with self.assertRaisesRegex(RuntimeError, "Unresolved"):
                self.migrate(key, **{key: []})
        self.assertEqual(self.admin("print(target.countDocuments())"), "0")
        first = self.migrate("first")
        self.assertEqual((first["source"], first["inserted"], first["target"]), (3, 3, 3))
        again = self.migrate("again")
        self.assertEqual(again["inserted"], 0)
        self.assertEqual(again["sha256"], first["sha256"])

        archive = self.root / "first/monolith.archive.gz"
        with archive.open("rb") as stream:
            command = ("mongorestore --gzip --archive --stopOnError "
                       "--nsFrom=monolith.ticket_comments --nsTo=restored.ticket_comments" + AUTH)
            execute(self.container, ["sh", "-c", command], stdin=stream, stdout=subprocess.DEVNULL)
        self.assertEqual(self.admin("""
            const restored = db.getSiblingDB("restored").ticket_comments
            const raw = c => EJSON.stringify(c.find().sort({_id: 1}).toArray(), {relaxed: false})
            print(raw(restored) === raw(source) && raw(target) === raw(source)
                && restored.getIndexes().length === 3 && target.getIndexes().length === 3)
        """), "true")
        self.assertEqual(shell(self.container, """
            const ticket = db.getSiblingDB("nexora_ticket")
            ticket.auth("nexora_ticket_app", """ + json.dumps(self.password) + """)
            print(ticket.ticket_comments.countDocuments())
            for (const other of ["monolith", "nexora_notification"]) {
                try { db.getSiblingDB(other).notifications.findOne() }
                catch (error) { print(error.code) }
            }
        """).splitlines(), ["3", "13", "13"])

        self.admin("""
            const sample = source.findOne({_id: "legacy"})
            delete sample.legacySqlId
            source.insertMany(Array.from({length: 501}, (_, i) => ({...sample, _id: "batch-" + i})))
        """)
        delta = self.migrate("delta")
        self.assertEqual((delta["inserted"], delta["target"]), (501, 504))
        self.admin('target.updateOne({_id: "legacy"}, {$set: {body: "changed"}})')
        with self.assertRaisesRegex(RuntimeError, "different or additional"):
            self.migrate("conflict")
        self.assertEqual(self.admin("""
            print(target.findOne({_id: "legacy"}).body === "changed"
                && source.findOne({_id: "legacy"}).body === "Nội bộ"
                && db.getSiblingDB("monolith").notifications.countDocuments() === 1
                && db.getSiblingDB("nexora_ticket").notifications.countDocuments() === 0)
        """), "true")


if __name__ == "__main__":
    unittest.main()
