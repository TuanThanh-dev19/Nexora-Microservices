"""Failure cases for offline reconciliation. No running databases required."""
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch

from reconcile_baseline import align_ticket, files, identity_gaps, OWNERS, compare_sql


class BaselineChecks(unittest.TestCase):
    def test_attachment_checks_bytes_even_when_size_matches(self):
        with TemporaryDirectory() as temp:
            folder = Path(temp)
            image = folder / "one"
            image.write_bytes(b"abc")
            before = files(lambda _: "one 3", folder)
            image.write_bytes(b"xyz")
            self.assertNotEqual(before, files(lambda _: "one 3", folder))

    def test_attachment_rejects_missing_truncated_and_external_files(self):
        with TemporaryDirectory() as temp:
            parent = Path(temp)
            folder = parent / "uploads"
            folder.mkdir()
            (folder / "short").write_bytes(b"a")
            (parent / "external").write_bytes(b"a")
            for row in ("missing 3", "short 3", "../external 1"):
                with self.subTest(row=row), self.assertRaises(ValueError):
                    files(lambda _: row, folder)

    def test_identity_gaps_only_accept_known_initialized_ticket_tables(self):
        self.assertEqual(identity_gaps(lambda _: ""), {})
        records = iter(["", "", "skills 10001 4"])
        self.assertEqual(identity_gaps(lambda _: next(records)), {"skills": 10001})
        for record in ("skills 10001 -1", "unexpected 7 4", "app_users 7 4"):
            records = iter(["", "", record])
            with self.subTest(record=record), self.assertRaises(ValueError):
                identity_gaps(lambda _: next(records))

    def test_table_inventory_and_row_difference_block_cutover(self):
        with self.assertRaisesRegex(ValueError, "inventory"):
            compare_sql(lambda _: "tickets")
        tables = "\n".join(table for names in OWNERS.values() for table in names.split())
        outputs = iter([tables, "app_users 6 1"])
        with self.assertRaisesRegex(ValueError, "app_users"):
            compare_sql(lambda _: next(outputs))

    @patch("reconcile_baseline.query")
    def test_reseed_rejects_invalid_input_before_executing_any_statement(self, query):
        for invalid in ({"app_users": 10}, {"skills": -1}, {"tickets": "7"}, {"tickets": 2**63}):
            with self.assertRaises(ValueError):
                align_ticket("unused", invalid)
        query.assert_not_called()


if __name__ == "__main__":
    unittest.main()
