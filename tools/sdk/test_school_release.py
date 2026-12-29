"""Recreate the external source contract entirely from the host's pinned fixtures."""
from contextlib import redirect_stdout
from io import StringIO
import json
from pathlib import Path
import stat
import sys
import tempfile
import unittest
from unittest.mock import patch
from zipfile import ZipFile, ZipInfo

import sdju
import sync


class SchoolReleaseTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.path = Path(folder.name) / "sdju-sources.zip"
        sdk = sync.check(sync.ROOT)
        self.revision = "a" * 40
        self.manifest = {
            "schema": 1, "school": "sdju", "version": "1.0.0", "revision": self.revision,
            "sdkRevision": sdk["revision"], "adapterApi": sdk["adapterApi"], "modules": {},
        }
        properties = {"adapterBundleVersion": "1.0.0", "adapterApiVersion": sdk["adapterApi"],
                      "sdkRevision": sdk["revision"], "jsonVersion": "0.1.0"}
        self.files = {"LICENSE": b"Example", "json/" + sdju.JSON_SOURCE: sync.content(sync.ROOT, sdju.COMMON)}
        self.manifest["modules"]["json"] = {"version": "0.1.0", "requires": []}
        for name, module in sdju.MODULES.items():
            lock = module.check(sync.ROOT, sdk)
            dependencies = ["epay"] if name == "card" else ["json"] if module.uses_json else []
            self.manifest["modules"][name] = {"version": lock["version"], "requires": dependencies}
            properties[name + "Version"] = lock["version"]
            if module.uses_sdk:
                contract = "".join(f"{sha}  {f}\n" for f, sha in lock["contracts"].items())
                self.files[name + "/contract.sha256"] = contract.encode()
            for path in module.files:
                self.files[name + "/src/" + path] = sync.content(sync.ROOT, module.src + path)
        self.files["gradle.properties"] = "".join(f"{k}={v}\n" for k, v in properties.items()).encode()
        self.manifest["sha256"] = {k: sync.digest(v) for k, v in self.files.items()}

    def bundle(self, link=None, duplicate=False):
        with ZipFile(self.path, "w") as archive:
            for key, raw in self.files.items():
                item = ZipInfo(key)
                if key == link:
                    item.external_attr = (stat.S_IFLNK | 0o777) << 16
                archive.writestr(item, raw)
            manifest = json.dumps(self.manifest)
            if duplicate:
                manifest = '{"schema":1,' + manifest[1:]
            archive.writestr("manifest.json", manifest)
        return sync.digest(self.path.read_bytes())

    def read(self, module=None, **options):
        return sdju.read_release(self.path, self.bundle(**options), sdju.selection(module))

    def test_reviewed_release_can_update_a_pair_without_writing_other_modules(self):
        incoming = self.read("card")
        self.assertEqual(set(incoming), {"card", "epay"})
        pending = sdju.plan(sync.ROOT, incoming)
        self.assertEqual(set(pending), {sync.ROOT / sdju.MODULES[key].lock for key in incoming})
        for lock in pending.values():
            self.assertEqual(json.loads(lock)["revision"], self.revision)

    def test_preview_checks_all_compatibility_before_writing(self):
        raw = self.files["seats/contract.sha256"]
        self.files["seats/contract.sha256"] = b"0" * 64 + raw[64:]
        self.manifest["sha256"]["seats/contract.sha256"] = sync.digest(self.files["seats/contract.sha256"])
        argv = ["sdju.py", "--preview", "--bundle", str(self.path), "--sha256", self.bundle()]
        with patch.object(sync, "write_snapshot") as write, redirect_stdout(StringIO()) as out:
            with patch.object(sys, "argv", argv), self.assertRaisesRegex(ValueError, "契约"):
                sdju.main()
            with patch.object(sys, "argv", argv + ["--module", "notice"]):
                sdju.main()
            write.assert_not_called()
        self.assertIn("sdju-notice/lock.json", out.getvalue())
        self.assertNotIn("sdju-seats", out.getvalue())

    def test_archive_digest_required_before_reading_contents(self):
        self.bundle()
        for digest in ("", "0" * 64):
            with self.assertRaisesRegex(ValueError, "SHA-256"):
                sdju.read_release(self.path, digest, sdju.selection(None))

    def test_refuse_corruption_extras_links_and_duplicate_manifest_fields(self):
        with self.assertRaisesRegex(ValueError, "普通源码"):
            self.read(link="LICENSE")
        with self.assertRaisesRegex(ValueError, "重复字段"):
            self.read(duplicate=True)
        self.files["LICENSE"] = b"tampered"
        with self.assertRaisesRegex(ValueError, "摘要"):
            self.read()
        self.files["../extra.kt"] = b""
        with self.assertRaisesRegex(ValueError, "清单"):
            self.read()

    def test_reject_unrecognized_school_schema_version_and_dependencies(self):
        for key, value in (("schema", True), ("schema", 2), ("school", "other"),
                           ("revision", [1]), ("version", 1),
                           ("version", "1.2.0"), ("sdkRevision", "f" * 40), ("revision", "HEAD")):
            with self.subTest(key=key), patch.dict(self.manifest, {key: value}), self.assertRaises(ValueError):
                self.read()
        self.manifest["modules"]["card"]["requires"] = []
        with self.assertRaisesRegex(ValueError, "依赖"):
            self.read("card")
