"""Verify the offline host inputs, or import them from a reviewed SDK Git commit."""
import argparse
import hashlib
import io
import json
from pathlib import Path
import re
import subprocess
import sys
from tempfile import NamedTemporaryFile
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[2]
VENDOR = "vendor/sdk/"
LOCK = VENDOR + "lock.json"
BASE = "com/sh1roko/sdjupocket/"
KOTLIN = "adapter-api/src/main/kotlin/"
# The host owns the destination list. An SDK checkout cannot add another APK asset or a .kt file.
CONTRACTS = {
    "academic": ["contracts/academic/AcademicModels", "contracts/academic/AcademicService", "contracts/academic/TermGpa"],
    "card": ["contracts/card/CardHistory", "data/model/CardModels", "data/remote/card/CardDataSource"],
    "electricity": ["contracts/electricity/ElectricityService", "data/model/ElecReading", "data/model/ElectricityHistory"],
    "map": ["contracts/map/CampusMapService", "data/map/CampusGeometry"],
    "notice": ["contracts/notice/NoticeDirectory", "contracts/notice/NoticeModels", "contracts/notice/NoticeServices"],
    "schedule": ["data/model/ScheduleIndex", "data/model/ScheduleModels", "data/model/SchedulePayload",
                 "data/model/SchoolCalendar", "data/model/SchoolSchedule"],
    "seats": ["contracts/seats/SeatService", "data/remote/seat/SeatModels"],
}
EXAMPLES = {"quick-note": "note", "next-course": "next", "assignment-focus": "focus", "week-schedule": "week"}
COMPAT = (
    "cases.json", "api1/schema.json", "api1/packages.json", "api1/examples/hello-world/resources/hello.txt",
    "api2/next-course.json", "api5/next-assignment.json", "api6/schedule-week.json",
)
VERSION = r"(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)"


def templates(prefix, entries):
    for template, view in entries.items():
        for item in ("manifest.json", f"views/{view}.json"):
            path = f"{prefix}/{template}/{item}"
            yield "sdk/" + path, VENDOR + path


def inputs():
    for module, files in CONTRACTS.items():
        for file in files:
            path = BASE + file + ".kt"
            yield KOTLIN + path, f"contracts/{module}/src/main/kotlin/{path}"
    for file in COMPAT:
        yield "sdk/compat/" + file, VENDOR + "compat/" + file
    yield from templates("compat/api1/examples", {"exam-countdown": "next", "hello-world": "main", "gpa-summary": "main"})
    yield from templates("examples", EXAMPLES)


def digest(data):
    return hashlib.sha256(data).hexdigest()


def read_sdk(repo):
    # Read committed bytes only. No SDK script runs in the host workspace.
    def git(*args):
        return subprocess.check_output(["git", "-C", str(repo), *args])

    revision = git("rev-parse", "--verify", "HEAD").decode().strip()
    blob = git("archive", "--format=zip", revision, "--", KOTLIN, "sdk/compat", "sdk/examples",
               "sdk/schema.json", "gradle.properties")
    with ZipFile(io.BytesIO(blob)) as archive:
        names = set(archive.namelist())
        expected = dict(inputs())
        unexpected = {n for n in names if (n.startswith(KOTLIN) and n.endswith(".kt")) or
                      (n.startswith("sdk/compat/") and n.endswith((".json", ".txt")))} - expected.keys()
        if unexpected:
            raise ValueError("请先审阅新增契约和兼容样例 " + ", ".join(sorted(unexpected)))
        missing = expected.keys() - names
        if missing:
            raise ValueError("SDK 缺少文件 " + ", ".join(sorted(missing)))
        protocol = json.loads(archive.read("sdk/schema.json"))["x-protocol"]
        versions = re.findall(r"^adapterApiVersion=(\S+)\s*$", archive.read("gradle.properties").decode(), re.M)
        if len(versions) != 1:
            raise ValueError("无法确定适配器版本")
        data = {dest: archive.read(src) for src, dest in expected.items()}
    lock = {
        "revision": revision,
        "componentSdk": protocol["sdk"],
        "pluginApi": protocol["api"],
        "adapterApi": versions[0],
        "sha256": {name: digest(content) for name, content in sorted(data.items())},
    }
    validate(lock)
    return lock, data


def validate(lock):
    if (not re.fullmatch("[a-f0-9]{40}", lock["revision"]) or
            not re.fullmatch(VERSION, lock["componentSdk"]) or lock["pluginApi"] != 8 or
            lock["adapterApi"] != "0.2.0"):
        raise ValueError("SDK 版本无效，或接口超出宿主支持范围")
    if set(lock["sha256"]) != {path for _, path in inputs()}:
        raise ValueError("SDK 锁定文件清单不完整或含有未批准的文件")


def content(root, name):
    path = root / name
    if path.is_symlink() or path.resolve() != path:
        raise ValueError("SDK 文件不能为链接 " + name)
    raw = path.read_bytes()
    # Only Kotlin sources may have Windows checkout EOLs. Fixtures must remain byte-exact.
    return raw.replace(b"\r\n", b"\n") if name.endswith(".kt") else raw


def check(root):
    lock = json.loads(content(root, LOCK))
    validate(lock)
    for name, expected in lock["sha256"].items():
        if digest(content(root, name)) != expected:
            raise ValueError("SDK 文件与锁定版本不一致 " + name)
    check_extras(root, lock)
    return lock


def check_extras(root, lock):
    for folder in ("compat", "examples"):
        for path in (root / VENDOR / folder).rglob("*"):
            if path.is_file() and path.relative_to(root).as_posix() not in lock["sha256"]:
                raise ValueError("请先审阅并移出未登记的 SDK 输入 " + str(path))


def replace_file(dst, raw):
    dst.parent.mkdir(parents=True, exist_ok=True)
    temporary = NamedTemporaryFile(dir=dst.parent, delete=False)
    try:
        with temporary:
            temporary.write(raw)
        Path(temporary.name).replace(dst)
    finally:
        Path(temporary.name).unlink(missing_ok=True)


def plan_snapshot(root, lock_name, lock, data, prefix=""):
    """Preflight every target before writing. A partial import can be retried from the same commit."""
    target = root / lock_name
    if target.is_symlink() or target.resolve() != target:
        raise ValueError("不能通过链接更新锁文件")
    # Previous revisions may have a different ABI or fewer inputs. Use only the old
    # digests at destinations explicitly allowed by this revision of the host.
    old = json.loads(content(root, lock_name))["sha256"] if target.exists() else {}
    pending = {}
    for name, expected in lock["sha256"].items():
        dst = root / (prefix + name)
        raw = data[name]
        if dst.is_symlink() or dst.resolve() != dst or digest(raw) != expected:
            raise ValueError("无法导入文件 " + name)
        if dst.exists():
            current = content(root, prefix + name)
            if current == raw:
                continue  # Includes an interrupted sync of this same SDK revision.
            if digest(current) != old.get(name):
                raise ValueError("目标文件有本地修改，停止覆盖 " + name)
        pending[dst] = raw
    pending[target] = (json.dumps(lock, indent=2) + "\n").encode()
    return pending


def write_snapshot(pending):
    # Each module's lock is inserted after its source files.
    for dst, raw in pending.items():
        replace_file(dst, raw)


def update(root, lock, data):
    validate(lock)
    check_extras(root, lock)
    write_snapshot(plan_snapshot(root, LOCK, lock, data))
    return check(root)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true", help="只读校验宿主快照，搭配 --from 逐项对照 SDK HEAD")
    parser.add_argument("--from", dest="source", type=Path, help="按 SDK 仓库当前 HEAD 更新，不执行其中的代码")
    args = parser.parse_args()
    if args.source:
        lock, data = read_sdk(args.source)
        if args.check:
            if check(ROOT) != lock:
                raise ValueError("本地锁定版本与 SDK HEAD 不一致")
        else:
            update(ROOT, lock, data)
    elif args.check:
        lock = check(ROOT)
    else:
        parser.error("请选择 --check 或 --from")
    print(f"SDK {lock['componentSdk']} / API {lock['pluginApi']} / adapter {lock['adapterApi']} "
          f"({len(lock['sha256'])} files, {lock['revision'][:12]})")


if __name__ == "__main__":
    try:
        main()
    except (ValueError, OSError, KeyError, TypeError, subprocess.CalledProcessError) as err:
        sys.exit(f"SDK check failed: {err}")
