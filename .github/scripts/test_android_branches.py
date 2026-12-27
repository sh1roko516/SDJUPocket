"""Run the workflow's actual pre-check offline. No checkout, network or signing credentials."""
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import textwrap
import unittest


WORKFLOW = Path(__file__).resolve().parents[1] / "workflows/android-ci.yml"


def bash():
    # On Windows the first bash on PATH can be the WSL launcher.
    git = shutil.which("git")
    if os.name == "nt" and git:
        git_bash = Path(git).resolve().parents[1] / "bin/bash.exe"
        if git_bash.is_file():
            return str(git_bash)
    return "bash"


class AndroidBranchesTest(unittest.TestCase):
    def test_build_requires_precheck(self):
        workflow = WORKFLOW.read_text(encoding="utf-8")
        target, build = workflow.split("\n  target:\n", 1)[1].split("\n  build:\n", 1)
        self.assertIn("    permissions: {}", target)
        self.assertNotIn("uses:", target)
        self.assertNotRegex(target, r"(?m)^[^#\n]*\bsecrets[.\[]")
        self.assertIn("allowed: ${{ steps.ref.outputs.allowed }}", target)
        self.assertIn("    needs: target\n", build)
        self.assertIn("    if: needs.target.outputs.allowed == 'true'\n", build)

    def test_actual_dispatch_script(self):
        workflow = WORKFLOW.read_text(encoding="utf-8")
        target = workflow.split("\n  target:\n", 1)[1].split("\n  build:\n", 1)[0]
        script = textwrap.dedent(target.split("        run: |\n", 1)[1])
        accepted = ("refs/heads/main", "refs/heads/release/v0.2.x", "refs/heads/release/v12.24.x")
        rejected = (
            "refs/heads/feature/test", "refs/heads/release/vdraft.x", "refs/heads/release/v1.2.3",
            "refs/heads/release/v1.2.xx", "refs/heads/release/v2_3.x", "refs/heads/release/v1.2.x/test",
            "refs/heads/release/v1.2.x.invalid.x", "refs/tags/main", "refs/tags/release/v1.2.x",
            "refs/pull/8/merge",
        )
        with tempfile.TemporaryDirectory() as tmp:
            for ref in accepted + rejected:
                with self.subTest(ref=ref):
                    out = Path(tmp) / "outputs"
                    out.write_text("", encoding="utf-8")
                    env = {"GITHUB_REF": ref, "GITHUB_OUTPUT": out.as_posix()}
                    subprocess.run([bash(), "--noprofile", "--norc", "-ec", script], env=env, check=True)
                    self.assertEqual("allowed=true" if ref in accepted else "", out.read_text().strip())
