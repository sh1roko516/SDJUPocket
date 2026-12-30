"""Offline lock checks exercise a temporary host. No SDK checkout or device is needed."""
import json
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import sync


class SyncTests(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name).resolve()
        self.lock = sync.check(sync.ROOT)
        self.files = {p: sync.content(sync.ROOT, p) for _, p in sync.inputs()}
        sync.update(self.root, self.lock, self.files)

    def test_examples_are_exact_bytes_and_kotlin_is_line_ending_independent(self):
        model = next(k for k in self.files if k.endswith(".kt"))
        (self.root / model).write_bytes(self.files[model].replace(b"\n", b"\r\n"))
        self.assertEqual(sync.check(self.root), self.lock)
        fixture = "vendor/sdk/compat/cases.json"
        (self.root / fixture).write_bytes(self.files[fixture] + b"\n")
        with self.assertRaisesRegex(ValueError, "cases.json"):
            sync.check(self.root)

    def test_interrupted_upgrade_retries_without_overwriting_unrelated_changes(self):
        incoming = {key: data + b"\n" for key, data in self.files.items()}
        new_lock = dict(self.lock, sha256={k: sync.digest(data) for k, data in incoming.items()})
        old = dict(self.lock, adapterApi="0.0.9")
        (self.root / sync.LOCK).write_text(json.dumps(old), encoding="utf-8")

        def interrupted(path, data):
            if path.name == "lock.json":
                raise OSError("disk full")
            replace(path, data)

        replace = sync.replace_file
        with patch.object(sync, "replace_file", interrupted), self.assertRaises(OSError):
            sync.update(self.root, new_lock, incoming)
        with self.assertRaises(ValueError):
            sync.check(self.root)
        self.assertEqual(sync.update(self.root, new_lock, incoming), new_lock)

    def test_conflicting_input_is_detected_before_any_change(self):
        first, *_, last = self.files
        (self.root / last).write_bytes(b"local")
        incoming = dict(self.files)
        incoming[first] += b"\n"
        self.lock["sha256"][first] = sync.digest(incoming[first])
        with self.assertRaisesRegex(ValueError, last):
            sync.update(self.root, self.lock, incoming)
        self.assertEqual((self.root / first).read_bytes(), self.files[first])
        self.assertEqual((self.root / last).read_bytes(), b"local")

    def test_rejects_unknown_input_or_incompatible_api(self):
        with self.assertRaises(ValueError):
            sync.update(self.root, dict(self.lock, pluginApi=self.lock["pluginApi"] + 1), self.files)
        with self.assertRaises(ValueError):
            sync.update(self.root, dict(self.lock, adapterApi="2.0.0"), self.files)
        (self.root / "vendor/sdk/examples/extra.txt").write_bytes(b"extra")
        with self.assertRaisesRegex(ValueError, "extra.txt"):
            sync.check(self.root)

    def test_missing_input_can_be_restored(self):
        name = "vendor/sdk/compat/cases.json"
        (self.root / name).unlink()
        with self.assertRaises(FileNotFoundError):
            sync.check(self.root)
        self.assertEqual(sync.update(self.root, self.lock, self.files), self.lock)
