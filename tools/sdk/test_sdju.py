"""Verify independently updatable SDJU snapshots without a network or adjacent repositories."""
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
        self.sdk = sync.check(sync.ROOT)
        files = {p: sync.content(sync.ROOT, p) for _, p in sync.inputs()}
        sync.update(self.root, self.sdk, files)
        sync.replace_file(self.root / sdju.COMMON, sync.content(sync.ROOT, sdju.COMMON))
        self.incoming = {
            name: (module.check(sync.ROOT, self.sdk),
                   {p: sync.content(sync.ROOT, module.src + p) for p in module.files})
            for name, module in sdju.MODULES.items()
        }
        sdju.update(self.root, self.incoming)
        self.notice = sdju.MODULES["notice"]
        self.schedule = sdju.MODULES["schedule"]

    def test_sdk_may_advance_but_each_contract_and_json_reader_must_match(self):
        self.sdk["revision"] = "e" * 40
        (self.root / sync.LOCK).write_text(json.dumps(self.sdk), encoding="utf-8")
        for name, (lock, sources) in self.incoming.items():
            self.assertEqual(sdju.MODULES[name].check(self.root, sync.check(self.root)), lock)
            for invalid in [dict(lock, adapterApi="0.2.0"), dict(lock, contracts={}), dict(lock, jsonSha256="")]:
                with self.assertRaises(ValueError):
                    sdju.update(self.root, {name: (invalid, sources)})

    def test_refuse_new_unreviewed_inputs(self):
        for module in sdju.MODULES.values():
            (self.root / module.src / "Unreviewed.kt").write_text("extra", encoding="utf-8")
            with self.assertRaisesRegex(ValueError, "Unreviewed.kt"):
                module.check(self.root, self.sdk)

    def test_local_edit_in_second_module_prevents_writes_to_first(self):
        local = self.root / self.schedule.src / sorted(self.schedule.files)[-1]
        local.write_bytes(b"uncommitted")
        lock, sources = self.incoming["notice"]
        data = {k: v + b"\n" for k, v in sources.items()}
        new = dict(lock, sha256={p: sync.digest(raw) for p, raw in data.items()})
        with self.assertRaisesRegex(ValueError, "SdjuScheduleSourceTest"):
            sdju.update(self.root, dict(self.incoming, notice=(new, data)))
        self.assertEqual(local.read_bytes(), b"uncommitted")
        self.assertEqual(self.notice.check(self.root, self.sdk), lock)
        sdju.update(self.root, {"notice": (new, data)})
        self.assertEqual(self.notice.check(self.root, self.sdk), new)
        self.assertEqual(local.read_bytes(), b"uncommitted")

    def test_snapshot_is_portable_across_windows_and_linux(self):
        for name, (lock, sources) in self.incoming.items():
            module = sdju.MODULES[name]
            for p, data in sources.items():
                (self.root / module.src / p).write_bytes(data.replace(b"\n", b"\r\n"))
            self.assertEqual(module.check(self.root, self.sdk), lock)
