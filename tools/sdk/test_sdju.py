"""Exercise adapter checks without a network, adjacent repositories or a real campus account."""
import json
import tempfile
import unittest
from pathlib import Path

import sdju
import sync


class AdapterSyncTest(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name).resolve()
        sdk = sync.check(sync.ROOT)
        files = {p: sync.content(sync.ROOT, p) for _, p in sync.inputs()}
        sync.update(self.root, sdk, files)
        self.lock = sdju.check(sync.ROOT)
        self.sources = {p: sync.content(sync.ROOT, sdju.SOURCE + p) for p in sdju.FILES}
        sdju.update(self.root, self.lock, self.sources)

    def test_sdk_revision_may_change_but_notice_contract_must_match(self):
        sdk = sync.check(self.root)
        sdk["revision"] = "e" * 40
        (self.root / sync.LOCK).write_text(json.dumps(sdk), encoding="utf-8")
        self.assertEqual(sdju.check(self.root), self.lock)
        for invalid in [dict(self.lock, adapterApi="0.2.0"), dict(self.lock, contracts={})]:
            with self.assertRaises(ValueError):
                sdju.update(self.root, invalid, self.sources)

    def test_refuse_local_edits_and_new_unreviewed_inputs(self):
        first, *_, last = sorted(self.sources)
        local = self.root / sdju.SOURCE / last
        local.write_bytes(b"uncommitted")
        incoming = dict(self.sources)
        incoming[first] += b"\n"
        hashes = {p: sync.digest(data) for p, data in incoming.items()}
        with self.assertRaisesRegex(ValueError, last):
            sdju.update(self.root, dict(self.lock, sha256=hashes), incoming)
        self.assertEqual(local.read_bytes(), b"uncommitted")
        self.assertEqual((self.root / sdju.SOURCE / first).read_bytes(), self.sources[first])
        local.write_bytes(self.sources[last])
        (local.parent / "Unreviewed.kt").write_text("extra", encoding="utf-8")
        with self.assertRaisesRegex(ValueError, "Unreviewed.kt"):
            sdju.check(self.root)

    def test_snapshot_is_portable_across_windows_and_linux(self):
        for p, data in self.sources.items():
            (self.root / sdju.SOURCE / p).write_bytes(data.replace(b"\n", b"\r\n"))
        self.assertEqual(sdju.check(self.root), self.lock)
