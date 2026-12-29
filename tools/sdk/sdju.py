"""Verify the SDJU notice sources or sync them from a reviewed adapter commit."""
import argparse
import json
import re
import subprocess
import sys

import sync

MODULE = "adapters/sdju-notice/"
LOCK = MODULE + "lock.json"
SOURCE = MODULE + "src/"
PACKAGE = "kotlin/com/sh1roko/sdjupocket/adapters/sdju/notice/"
FILES = {
    f"{kind}/{PACKAGE}{name}.kt"
    for kind, names in (
        ("main", ("NoticeJson", "NoticeParser", "SdjuNoticeDirectory", "SdjuNoticeSources")),
        ("test", ("NoticeParserTest", "SdjuNoticeSourcesTest")),
    )
    for name in names
}


def validate(root, lock):
    sdk = sync.check(root)
    contracts = {p.split("/")[-1]: sha for p, sha in sdk["sha256"].items() if p.startswith("contracts/notice/")}
    if not re.fullmatch(r"[a-f0-9]{40}", lock["sdkRevision"]) or not contracts or (
            lock["contracts"] != contracts or lock["adapterApi"] != sdk["adapterApi"]):
        raise ValueError("学校适配器与宿主的资讯契约或接口版本不一致")
    if not re.fullmatch(r"[a-f0-9]{40}", lock["revision"]) or not re.fullmatch(sync.VERSION, lock["version"]):
        raise ValueError("学校适配器版本或提交无效")
    if set(lock["sha256"]) != FILES:
        raise ValueError("请审阅新增或移除的资讯源码和用例")
    src = root / SOURCE
    if src.resolve() != src:
        raise ValueError("适配器源码目录不能为链接")
    for path in src.rglob("*"):
        if path.is_symlink() or (not path.is_dir() and path.relative_to(src).as_posix() not in FILES):
            raise ValueError("发现未登记的适配器文件或链接 " + str(path))


def read_adapter(repo):
    def git(*args):
        return subprocess.check_output(["git", "--no-replace-objects", "-C", str(repo), *args])

    rev = git("rev-parse", "--verify", "HEAD^{commit}").decode().strip()
    # Read only Git blobs. Never evaluate the adapter's build scripts in the host.
    entries = git("ls-tree", "-r", "-z", rev + ":notice/src").decode().split("\0")
    paths = set()
    for entry in filter(None, entries):
        meta, path = entry.split("\t", 1)
        if not meta.startswith("100644 blob "):
            raise ValueError("适配器源码必须是普通文件 " + path)
        paths.add(path)
    if paths != FILES:
        raise ValueError("请先审阅适配器的输入变化 " + ", ".join(sorted(paths ^ FILES)))
    contracts = {}
    for row in git("show", rev + ":notice/contract.sha256").decode().splitlines():
        sha, name = row.split("  ")
        if name in contracts or not re.fullmatch("[a-f0-9]{64}", sha):
            raise ValueError("资讯契约摘要重复或无效")
        contracts[name] = sha
    props = git("show", rev + ":gradle.properties").decode()

    def value(key):
        values = re.findall("^" + key + "=(.*)$", props, re.MULTILINE)
        if len(values) != 1:
            raise ValueError("缺少或重复定义 " + key)
        return values[0]

    data = {p: git("show", rev + ":notice/src/" + p).replace(b"\r\n", b"\n") for p in sorted(paths)}
    lock = {
        "revision": rev,
        "version": value("noticeVersion"),
        "sdkRevision": value("sdkRevision"),
        "adapterApi": value("adapterApiVersion"),
        "contracts": contracts,
        "sha256": {p: sync.digest(data[p]) for p in data},
    }
    return lock, data


def check(root):
    lock = json.loads(sync.content(root, LOCK))
    validate(root, lock)
    for name, expected in lock["sha256"].items():
        if sync.digest(sync.content(root, SOURCE + name)) != expected:
            raise ValueError("资讯适配器与锁定版本不一致 " + name)
    return lock


def update(root, lock, data):
    validate(root, lock)
    sync.write_snapshot(root, LOCK, lock, data, prefix=SOURCE)
    return check(root)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--from", dest="repo", help="从独立适配器仓的已提交源码更新")
    parser.add_argument("--check", action="store_true", help="只读核对当前输入，可与 --from 同时使用")
    args = parser.parse_args()
    if args.repo:
        lock, data = read_adapter(args.repo)
        if args.check:
            if check(sync.ROOT) != lock:
                raise ValueError("主仓快照与指定的适配器提交不一致")
        else:
            update(sync.ROOT, lock, data)
    elif args.check:
        lock = check(sync.ROOT)
    else:
        parser.error("请选择 --check 或 --from")
    print(f"SDJU notice {lock['version']} / API {lock['adapterApi']} ({len(FILES)} files, {lock['revision'][:12]})")


if __name__ == "__main__":
    try:
        main()
    except (ValueError, OSError, KeyError, TypeError, subprocess.CalledProcessError) as err:
        sys.exit(f"SDJU check failed: {err}")
