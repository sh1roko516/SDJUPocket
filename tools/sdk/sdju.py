"""Verify or import reviewed SDJU adapters. Only Git blobs are consumed, never build scripts."""
import argparse
import json
import re
import subprocess
import sys

import sync


JSON_SOURCE = "src/main/kotlin/com/sh1roko/sdjupocket/core/common/BoundedJson.kt"
COMMON = "core/common/" + JSON_SOURCE


class Module:
    def __init__(self, name, main, tests):
        self.name = name
        directory = f"adapters/sdju-{name}/"
        self.lock = directory + "lock.json"
        self.src = directory + "src/"
        package = f"kotlin/com/sh1roko/sdjupocket/adapters/sdju/{name}"
        self.files = {
            f"{kind}/{package}/{stem}.kt"
            for kind, stems in (("main", main), ("test", tests))
            for stem in stems
        }

    def validate(self, root, lock, sdk):
        contracts = {p.split("/")[-1]: sha for p, sha in sdk["sha256"].items()
                     if p.startswith(f"contracts/{self.name}/")}
        if not contracts or lock["contracts"] != contracts or lock["adapterApi"] != sdk["adapterApi"]:
            raise ValueError(f"{self.name} 的契约或接口版本与宿主不一致")
        if lock["jsonSha256"] != sync.digest(sync.content(root, COMMON)):
            raise ValueError("请先核对宿主与适配器的共用 JSON 解析实现")
        if (not all(re.fullmatch(r"[a-f0-9]{40}", lock[k]) for k in ("revision", "sdkRevision")) or
                not all(re.fullmatch(sync.VERSION, lock[k]) for k in ("version", "jsonVersion"))):
            raise ValueError("学校适配器版本或提交无效")
        if set(lock["sha256"]) != self.files:
            raise ValueError(f"请审阅 {self.name} 新增或移除的源码和用例")
        src = root / self.src
        if src.resolve() != src:
            raise ValueError("适配器源码目录不能为链接")
        for path in src.rglob("*"):
            if path.is_symlink() or (not path.is_dir() and path.relative_to(src).as_posix() not in self.files):
                raise ValueError("发现未登记的适配器文件或链接 " + str(path))

    def check(self, root, sdk):
        lock = json.loads(sync.content(root, self.lock))
        self.validate(root, lock, sdk)
        for name, expected in lock["sha256"].items():
            if sync.digest(sync.content(root, self.src + name)) != expected:
                raise ValueError("适配器与锁定版本不一致 " + name)
        return lock


MODULES = {
    "notice": Module("notice", ("NoticeParser", "SdjuNoticeDirectory", "SdjuNoticeSources"),
                     ("NoticeParserTest", "SdjuNoticeSourcesTest")),
    "schedule": Module("schedule", ("SdjuScheduleSource",), ("SdjuScheduleSourceTest",)),
    "academic": Module("academic", ("AcademicRecords", "AcademicScript", "SdjuAcademicSession",
                                    "SdjuAcademicSource", "TrainingPlan"),
                       ("AcademicRecordsTest", "SdjuAcademicSourceTest")),
}


def read_adapters(repo, modules):
    def git(*args):
        return subprocess.check_output(["git", "--no-replace-objects", "-C", str(repo), *args])

    rev = git("rev-parse", "--verify", "HEAD^{commit}").decode().strip()

    def blob(path):
        return git("show", rev + ":" + path).replace(b"\r\n", b"\n")

    def verify_files(directory, expected):
        entries = git("ls-tree", "-r", "-z", rev + ":" + directory).decode().split("\0")
        paths = set()
        for entry in filter(None, entries):
            meta, path = entry.split("\t", 1)
            if not meta.startswith("100644 blob "):
                raise ValueError("适配器源码必须是普通文件 " + path)
            paths.add(path)
        if paths != expected:
            raise ValueError("请先审阅适配器的输入变化 " + ", ".join(sorted(paths ^ expected)))

    props = blob("gradle.properties").decode()

    def value(key):
        values = re.findall("^" + key + "=(.*)$", props, re.MULTILINE)
        if len(values) != 1:
            raise ValueError("缺少或重复定义 " + key)
        return values[0]

    verify_files("json/src/main", {JSON_SOURCE.removeprefix("src/main/")})
    common = {
        "revision": rev, "sdkRevision": value("sdkRevision"), "adapterApi": value("adapterApiVersion"),
        "jsonVersion": value("jsonVersion"), "jsonSha256": sync.digest(blob("json/" + JSON_SOURCE)),
    }
    incoming = {}
    for module in modules:
        name = module.name
        verify_files(name + "/src", module.files)
        contracts = {}
        for row in blob(name + "/contract.sha256").decode().splitlines():
            sha, file = row.split("  ")
            if file in contracts or not re.fullmatch(r"[a-f0-9]{64}", sha):
                raise ValueError("契约摘要重复或无效")
            contracts[file] = sha
        data = {p: blob(name + "/src/" + p) for p in sorted(module.files)}
        lock = {
            **common,
            "version": value(name + "Version"),
            "contracts": contracts,
            "sha256": {p: sync.digest(raw) for p, raw in data.items()},
        }
        incoming[name] = lock, data
    return incoming


def update(root, incoming):
    sdk = sync.check(root)
    pending = {}
    for name, (lock, data) in incoming.items():
        module = MODULES[name]
        module.validate(root, lock, sdk)
        pending.update(sync.plan_snapshot(root, module.lock, lock, data, prefix=module.src))
    # A local edit in any requested module must block writes to the others.
    sync.write_snapshot(pending)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--from", dest="repo", help="从独立适配器仓的已提交源码更新")
    parser.add_argument("--check", action="store_true", help="只读核对当前输入，可与 --from 同时使用")
    parser.add_argument("--module", choices=MODULES, help="仅处理指定模块，默认处理全部")
    args = parser.parse_args()
    if not args.check and not args.repo:
        parser.error("请选择 --check 或 --from")
    modules = [MODULES[args.module]] if args.module else list(MODULES.values())
    incoming = read_adapters(args.repo, modules) if args.repo else {}
    if not args.check:
        update(sync.ROOT, incoming)
    sdk = sync.check(sync.ROOT)
    for module in modules:
        lock = module.check(sync.ROOT, sdk)
        if incoming and lock != incoming[module.name][0]:
            raise ValueError(f"{module.name} 快照与指定的适配器提交不一致")
        print(f"SDJU {module.name} {lock['version']} / API {lock['adapterApi']} "
              f"({len(module.files)} files, {lock['revision'][:12]})")


if __name__ == "__main__":
    try:
        main()
    except (ValueError, OSError, KeyError, TypeError, subprocess.CalledProcessError) as err:
        sys.exit(f"SDJU check failed: {err}")
