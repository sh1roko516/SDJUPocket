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
        for name, (lock, _) in self.incoming.items():
            module = sdju.MODULES[name]
            self.assertEqual(module.check(self.root, sync.check(self.root)), lock)
            for field, value in (("adapterApi", "0.1.0"), ("contracts", {}), ("jsonSha256", "")):
                with self.subTest(module=name, field=field), self.assertRaises(ValueError):
                    module.validate(self.root, dict(lock, **{field: value}), self.sdk)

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

    def test_card_and_epay_share_a_revision_without_extra_sdk_or_json_copies(self):
        for name in ("card", "epay"):
            self.assertEqual(["epay", "card"], [m.name for m in sdju.selection(name)])
            with self.assertRaisesRegex(ValueError, "card 和 epay"):
                sdju.update(self.root, {name: self.incoming[name]})
        lock, data = self.incoming["epay"]
        self.assertNotIn("contracts", lock)
        self.assertNotIn("jsonSha256", self.incoming["card"][0])
        with self.assertRaisesRegex(ValueError, "card 和 epay"):
            sdju.update(self.root, dict(self.incoming, epay=(dict(lock, revision="0" * 40), data)))

    def test_seats_and_map_do_not_pin_each_others_contracts(self):
        for name in ("seats", "map"):
            module, = sdju.selection(name)
            lock, _ = self.incoming[name]
            self.assertEqual(len(lock["contracts"]), 2)
            self.assertEqual("jsonSha256" in lock, name == "map")
            other = self.incoming["seats" if name == "map" else "map"][0]
            with self.assertRaisesRegex(ValueError, "契约"):
                module.validate(self.root, dict(lock, contracts=other["contracts"]), self.sdk)
            sdju.update(self.root, {name: self.incoming[name]})

    def test_meter_can_sync_without_touching_card_or_epay(self):
        module, = sdju.selection("electricity")
        card = self.root / sdju.MODULES["card"].lock
        card.write_bytes(b"local work")
        lock, data = self.incoming["electricity"]
        updated = dict(lock, revision="a" * 40)
        sdju.update(self.root, {"electricity": (updated, data)})
        self.assertEqual(updated, module.check(self.root, self.sdk))
        self.assertEqual(b"local work", card.read_bytes())

    def test_snapshot_is_portable_across_windows_and_linux(self):
        for name, (lock, sources) in self.incoming.items():
            module = sdju.MODULES[name]
            for p, data in sources.items():
                (self.root / module.src / p).write_bytes(data.replace(b"\n", b"\r\n"))
            self.assertEqual(module.check(self.root, self.sdk), lock)
