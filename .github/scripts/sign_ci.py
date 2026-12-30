"""Sign CI APKs after Gradle, leaving the unsigned production input untouched."""
import base64
import binascii
import os
from pathlib import Path
import re
import shutil
import subprocess
from tempfile import TemporaryDirectory

ALIAS = "sdjupocket-ci"
# Pin the public certificate so a misplaced keystore cannot change the update identity.
CERT_SHA256 = "15df361661ff87bbe3180684d407ca452c6db55038bb217daaa7dbe298538f13"
ROOT = Path(".")


def sign(unsigned, target, encoded, password):
    tools = Path(os.environ["ANDROID_HOME"]) / "build-tools" / "37.0.0"
    align = tools / ("zipalign.exe" if os.name == "nt" else "zipalign")
    signer = tools / ("apksigner.bat" if os.name == "nt" else "apksigner")
    with TemporaryDirectory(dir=os.environ.get("RUNNER_TEMP")) as tmp:
        key = Path(tmp) / "ci.p12"
        aligned = Path(tmp) / "aligned.apk"
        signed = Path(tmp) / "signed.apk"
        key.write_bytes(base64.b64decode(encoded, validate=True))
        subprocess.run([align, "-P", "16", "4", unsigned, aligned], check=True)
        subprocess.run([
            signer, "sign", "--ks", key, "--ks-type", "PKCS12", "--ks-key-alias", ALIAS,
            "--ks-pass", "env:CI_KEYSTORE_PASSWORD", "--key-pass", "env:CI_KEYSTORE_PASSWORD",
            "--v4-signing-enabled", "false", "--out", signed, aligned,
        ], check=True, env={**os.environ, "CI_KEYSTORE_PASSWORD": password},
            stdout=subprocess.PIPE, stderr=subprocess.PIPE)
        key.unlink()
        report = subprocess.check_output([signer, "verify", "--print-certs", signed])
        digests = re.findall(rb"certificate SHA-256 digest:\s*([a-fA-F0-9]{64})", report)
        if [digest.lower() for digest in digests] != [CERT_SHA256.encode()]:
            raise SystemExit("CI signing certificate mismatch. Check the dedicated CI keystore.")
        subprocess.run([align, "-c", "-P", "16", "4", signed], check=True)
        # Runner temp and workspace may live on different volumes.
        shutil.copyfile(signed, target)


def validate_dev_id(apk, expected):
    tools = Path(os.environ["ANDROID_HOME"]) / "build-tools" / "37.0.0"
    aapt = tools / ("aapt2.exe" if os.name == "nt" else "aapt2")
    actual = subprocess.check_output([aapt, "dump", "packagename", apk], text=True).strip()
    if actual != expected:
        raise SystemExit(f"Unexpected application ID for {apk.name}. Expected {expected}.")


def main():
    encoded = os.environ.pop("CI_KEYSTORE_BASE64", "").strip()
    password = os.environ.pop("CI_KEYSTORE_PASSWORD", "")
    module = os.environ["APK_MODULE"]
    dev = os.environ["GITHUB_REF"] == "refs/heads/release/v1.0.x"
    if module != ("shell" if dev else "app"):
        raise SystemExit("APK module does not match the workflow branch.")
    prefix = "SDJUPocket-Dev" if dev else "SDJUPocket"
    outputs = ROOT / module / "build/outputs/apk"
    unsigned = outputs / "release" / f"{module}-release-unsigned.apk"
    debug = outputs / "debug" / f"{module}-debug.apk"
    if not unsigned.is_file() or not debug.is_file():
        raise SystemExit("Expected both Debug and Release build outputs.")
    if dev:
        validate_dev_id(unsigned, "com.sh1roko.sdjupocket.dev")
        validate_dev_id(debug, "com.sh1roko.sdjupocket.dev.debug")
    if bool(encoded) != bool(password):
        raise SystemExit("Configure both CI_KEYSTORE_BASE64 and CI_KEYSTORE_PASSWORD.")
    if encoded:
        sha = os.environ["GITHUB_SHA"][:7]
        if not re.fullmatch("[0-9a-f]{7}", sha):
            raise SystemExit("Invalid commit SHA.")
        apk = unsigned.parent / f"{prefix}-ci-{sha}-release.apk"
        try:
            sign(unsigned, apk, encoded, password)
        except binascii.Error:
            raise SystemExit("CI_KEYSTORE_BASE64 must contain single-line Base64.") from None
        except subprocess.CalledProcessError as exc:
            raise SystemExit(f"CI {Path(exc.cmd[0]).stem} {exc.cmd[1]} failed. Check keystore and SDK.") from None
        print(f"Verified CI certificate SHA-256: {CERT_SHA256}")
    else:
        print("::warning::CI signing secrets absent. Keeping unsigned APK in Actions artifacts only.")
        apk = unsigned
    with open(os.environ["GITHUB_OUTPUT"], "a", encoding="utf-8") as output:
        output.write(f"artifact_name={prefix}-APKs\ndebug_apk={debug.as_posix()}\n")
        output.write(f"release_apk={apk.as_posix()}\nsigned={str(bool(encoded)).lower()}\n")


if __name__ == "__main__":
    main()
