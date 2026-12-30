"""Offline checks. No repository credentials or Telegram requests."""
import contextlib
import io
import os
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

import sign_ci
import telegram_notify as tg


class CiTest(unittest.TestCase):
    def setUp(self):
        self.stack = contextlib.ExitStack()
        self.addCleanup(self.stack.close)
        root = Path(self.stack.enter_context(tempfile.TemporaryDirectory()))
        self.stack.enter_context(patch.object(sign_ci, "ROOT", root))
        outputs = root / "app/build/outputs/apk"
        release = outputs / "release"
        release.mkdir(parents=True)
        self.debug = outputs / "debug/app-debug.apk"
        self.debug.parent.mkdir()
        self.unsigned = release / "app-release-unsigned.apk"
        self.signed = release / "SDJUPocket-ci-abcdef0-release.apk"
        self.debug.write_bytes(b"debug")
        self.unsigned.write_bytes(b"unsigned")
        self.output = root / "outputs"
        self.stack.enter_context(patch.dict(os.environ, {
            "APK_MODULE": "app",
            "GITHUB_REF": "refs/heads/main",
            "GITHUB_SHA": "abcdef012345",
            "GITHUB_OUTPUT": str(self.output),
            "TG_BOT_TOKEN": "fake",
            "TG_CHANNEL_ID": "fixture",
            "TG_MESSAGE_ID": "123",
            "COMMIT_MESSAGE": "fixture",
            "JOB_STATUS": "success",
            "BUILD_OUTCOME": "success",
            "SIGN_OUTCOME": "success",
            "UPLOAD_OUTCOME": "success",
            "DEBUG_APK": str(self.debug),
        }, clear=True))
        self.real_call = tg.call
        self.call = self.stack.enter_context(patch.object(tg, "call", return_value={}))
        self.stack.enter_context(contextlib.redirect_stdout(io.StringIO()))

    def run_pipeline(self):
        sign_ci.main()
        outputs = dict(line.split("=", 1) for line in self.output.read_text().splitlines())
        self.artifact = outputs["artifact_name"]
        os.environ.update(DEBUG_APK=outputs["debug_apk"], RELEASE_APK=outputs["release_apk"],
                          RELEASE_SIGNED=outputs["signed"])
        tg.ci_finish()
        self.assertEqual("editMessageText", self.call.call_args_list[0].args[1])
        return [Path(c.args[3][0][1]) for c in self.call.call_args_list if c.args[1] == "sendDocument"]

    def test_no_keys_never_posts_unsigned_apk(self):
        self.assertEqual([self.debug], self.run_pipeline())
        self.assertEqual("false", os.environ["RELEASE_SIGNED"])
        self.assertIn("未配置", self.call.call_args_list[0].args[2]["text"])

    def test_signed_target_passed_to_telegram(self):
        os.environ.update(CI_KEYSTORE_BASE64="fixture", CI_KEYSTORE_PASSWORD="fixture")
        with patch.object(sign_ci, "sign", side_effect=lambda src, dst, *_: dst.write_bytes(b"signed")):
            self.assertEqual([self.debug, self.signed], self.run_pipeline())
        self.assertIn("CI 专用签名", self.call.call_args.args[2]["caption"])
        self.assertEqual("SDJUPocket-APKs", self.artifact)
        self.assertEqual(b"unsigned", self.unsigned.read_bytes())

    def dev_outputs(self):
        os.environ.update(APK_MODULE="shell", GITHUB_REF="refs/heads/release/v1.0.x",
                          CI_KEYSTORE_BASE64="fixture", CI_KEYSTORE_PASSWORD="fixture",
                          ANDROID_HOME="fake-sdk")
        outputs = sign_ci.ROOT / "shell/build/outputs/apk"
        debug = outputs / "debug/shell-debug.apk"
        unsigned = outputs / "release/shell-release-unsigned.apk"
        for path in (debug, unsigned):
            path.parent.mkdir(parents=True)
            path.write_bytes(b"dev")
        return debug, unsigned

    def test_dev_signs_and_uploads_only_shell(self):
        debug, unsigned = self.dev_outputs()
        signed = unsigned.parent / "SDJUPocket-Dev-ci-abcdef0-release.apk"
        ids = ["com.sh1roko.sdjupocket.dev\n", "com.sh1roko.sdjupocket.dev.debug\n"]
        with patch("subprocess.check_output", side_effect=ids) as aapt, \
                patch.object(sign_ci, "sign", side_effect=lambda src, dst, *_: dst.write_bytes(b"signed")) as sign:
            self.assertEqual([debug, signed], self.run_pipeline())
        self.assertEqual([unsigned, debug], [c.args[0][-1] for c in aapt.call_args_list])
        sign.assert_called_once_with(unsigned, signed, "fixture", "fixture")
        self.assertEqual("SDJUPocket-Dev-APKs", self.artifact)
        self.assertIn("Dev CI", self.call.call_args_list[0].args[2]["text"])
        self.assertIn("Dev Release", self.call.call_args.args[2]["caption"])
        self.assertFalse(self.signed.exists())

    def test_dev_must_never_fall_back_to_app(self):
        os.environ.update(APK_MODULE="shell", GITHUB_REF="refs/heads/release/v1.0.x")
        with self.assertRaisesRegex(SystemExit, "Expected both"):
            sign_ci.main()
        for ref, module in [("release/v1.0.x", "app"), ("main", "shell"), ("release/v0.1.x", "shell")]:
            os.environ.update(GITHUB_REF="refs/heads/" + ref, APK_MODULE=module)
            with self.assertRaisesRegex(SystemExit, "module"):
                sign_ci.main()
        self.assertFalse(self.output.exists())

    def test_dev_rejects_wrong_application_id_before_signing(self):
        self.dev_outputs()
        with patch("subprocess.check_output", return_value="com.sh1roko.sdjupocket"), \
                patch.object(sign_ci, "sign") as sign, self.assertRaisesRegex(SystemExit, "application ID"):
            sign_ci.main()
        sign.assert_not_called()
        self.assertFalse(self.output.exists())

    def test_partial_config_fails_closed(self):
        for key in ("CI_KEYSTORE_PASSWORD", "CI_KEYSTORE_BASE64"):
            os.environ[key] = "fixture"
            with self.assertRaises(SystemExit):
                sign_ci.main()
            self.assertFalse(self.output.exists())

    def test_no_documents_on_failure_or_cancellation(self):
        for key in ("SIGN_OUTCOME", "UPLOAD_OUTCOME", "BUILD_OUTCOME", "JOB_STATUS"):
            with patch.dict(os.environ, {key: "cancelled" if key == "JOB_STATUS" else "failure"}):
                self.call.reset_mock()
                tg.ci_finish()
                self.call.assert_called_once()
                text = self.call.call_args.args[2]["text"]
                self.assertIn("已取消" if key == "JOB_STATUS" else "未通过", text)

    def test_debug_failure_still_attempts_release(self):
        os.environ.update(RELEASE_SIGNED="true", RELEASE_APK=str(self.signed))
        self.signed.touch()
        self.call.side_effect = [{}, RuntimeError("timeout"), {}]
        with self.assertRaises(SystemExit):
            tg.ci_finish()
        self.assertEqual(3, self.call.call_count)
        self.assertEqual(str(self.signed), self.call.call_args.args[3][0][1])

    def test_no_token_in_connection_errors(self):
        with patch("urllib.request.urlopen", side_effect=OSError("URL contains private-token")):
            with self.assertRaises(RuntimeError) as ctx:
                self.real_call("private-token", "sendMessage", {})
            self.assertNotIn("private-token", str(ctx.exception))

    def test_redirect_does_not_forward_github_authorization(self):
        with patch("urllib.request.urlopen") as open_url:
            tg.github_request("https://api.github.com/example", "test-token")
            request = open_url.call_args.args[0]
            self.assertEqual("Bearer test-token", request.get_header("Authorization"))
            self.assertNotIn("Authorization", request.headers)
