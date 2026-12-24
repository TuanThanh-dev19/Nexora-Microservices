"""Offline, read-only analysis of a single-writer window between two verified snapshots."""
from copy import deepcopy
from datetime import datetime

from bson import decode, encode

from migrate_notifications import check_target, classify, counts, split
from notification_snapshot import AUDIT, INBOX, QUARANTINE, SOURCE, TARGET, require


def reconcile(state, references):
    expected = split(state, classify(state, *references))
    check_target(state, expected, complete=True)
    return counts(expected)


def first_read(previous, current):
    before, after = decode(previous), decode(current)
    require(before.get("readAt") is None and not before.get("read"), "Read timestamp changed or reverted")
    require(isinstance(after.get("readAt"), datetime) and after.get("read") is True, "Invalid read transition")
    for item in (before, after):
        item.pop("read", None)
        item.pop("readAt", None)
    require(encode(before) == encode(after), "Notification content or ownership changed")


def project(checkpoint, frozen, references, writer):
    """Compute the complete expected state without writing either database.

    A forward window allows new source notifications and append-only audit entries.
    Failback only accepts first reads on previously matched active documents.
    """
    require(writer in (SOURCE, TARGET), "Invalid writer")
    reconcile(checkpoint, references)
    require(checkpoint.keys() == frozen.keys(), "Snapshot scope changed")
    for key, old in checkpoint.items():
        current = frozen[key]
        require(current and (current.uuid, current.indexes) == (old.uuid, old.indexes),
                "Collection replaced or indexes changed")
        if key[0] != writer or key[1] == QUARANTINE:
            require(current == old, "Unexpected write to frozen data")

    expected = deepcopy(frozen)
    if writer == SOURCE:
        # Never reclassify a quarantined row, even if a numeric ID is reused.
        old_quarantine = checkpoint[TARGET, QUARANTINE].rows
        for key, raw in old_quarantine.items():
            require(frozen[SOURCE, INBOX].rows.get(key) == raw, "Quarantined notification changed")
        rows = split(frozen, classify(frozen, *references))
        for name, documents in rows.items():
            expected[TARGET, name].rows = documents
    else:
        require(frozen[TARGET, AUDIT] == checkpoint[TARGET, AUDIT], "Review new or changed audit events")
        require(frozen[TARGET, INBOX].rows.keys() == checkpoint[TARGET, INBOX].rows.keys(),
                "Review unmatched Notification events")
        expected[SOURCE, INBOX].rows.update(frozen[TARGET, INBOX].rows)

    for name in (INBOX, AUDIT):
        after = frozen[writer, name].rows
        for key, raw in checkpoint[writer, name].rows.items():
            require(key in after, "Document deleted")
            if after[key] != raw:
                require(name == INBOX, "Audit event modified")
                first_read(raw, after[key])
    reconcile(expected, references)
    return expected
