"""Deterministic failure cases for the MSS301 delivery window."""
import unittest
from unittest.mock import patch

from check_delivery_window import channels, check_window, offsets, outboxes

ROUTES = channels({})
SQL = "inbox:1:1\naudit:1:1"
ENDS = "\n".join(f"{topic}:{p}:{int(topic == source and p == 0)}"
                 for source, _, dlt in ROUTES.values() for topic in (source, dlt) for p in range(2))
GROUPS = "\n".join(f"{group} {source} {partition} {position} consumer host client"
                   for source, group, _ in ROUTES.values()
                   for partition, position in enumerate(("1 1 0", "- 0 -")))


class DeliveryWindowTest(unittest.TestCase):
    def test_accepts_only_complete_and_stable_samples(self):
        with patch("check_delivery_window.docker", side_effect=[ENDS, GROUPS] * 2):
            check_window(lambda _: SQL, "broker", ROUTES, 2)

    def test_missing_broker_and_unpublished_or_missing_rows_block(self):
        with self.assertRaisesRegex(ValueError, "No broker"):
            check_window(lambda _: SQL, None, ROUTES, 2)
        for output in ("", "inbox:1:1", "inbox:1:1\ninbox:1:1", "inbox:2:1\naudit:1:1", "inbox:1:1\naudit:1:0"):
            with self.subTest(output=output), self.assertRaises(ValueError):
                outboxes(output)

    def test_rejects_lag_missing_offset_inactive_consumer_or_wrong_group(self):
        for report in ("", GROUPS.replace("1 1 0", "0 1 1"), GROUPS.replace("1 1 0", "- 1 -"),
                       GROUPS.replace("consumer", "-"), GROUPS.replace("notification.v1", "other"),
                       GROUPS.replace("- 0 -", "0 2 0"), GROUPS + "\n" + GROUPS):
            with self.subTest(report=report), self.assertRaises(ValueError):
                offsets(ROUTES, 2, outboxes(SQL), ENDS, report)

    def test_rejects_missing_partitions_and_either_dlt(self):
        for report in ("", ENDS.rsplit("\n", 1)[0], ENDS + "\n" + ENDS,
                       *(ENDS.replace(dlt + ":1:0", dlt + ":1:1") for _, _, dlt in ROUTES.values())):
            with self.subTest(report=report), self.assertRaises(ValueError):
                offsets(ROUTES, 2, outboxes(SQL), report, GROUPS)

    def test_rejects_changed_offsets_even_when_lag_returns_to_zero(self):
        with patch("check_delivery_window.docker", side_effect=[
                ENDS, GROUPS, ENDS.replace(":0:1", ":0:2"), GROUPS.replace("1 1 0", "2 2 0")]):
            with self.assertRaisesRegex(ValueError, "Writes detected"):
                check_window(lambda _: SQL, "broker", ROUTES, 2)


if __name__ == "__main__":
    unittest.main()
