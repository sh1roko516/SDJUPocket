#!/usr/bin/env python
"""Create a small sanitized schedule sample (2 teaching weeks) for the repo."""
import json, os, shutil

HERE = os.path.dirname(os.path.abspath(__file__))
raw_dir = os.path.join(HERE, "samples")
keep = os.path.join(HERE, "raw", "jwgl", "samples")
os.makedirs(keep, exist_ok=True)
for fn in os.listdir(raw_dir):
    if fn.startswith("jwgl_schedule_") and fn.endswith(".json"):
        shutil.move(os.path.join(raw_dir, fn), os.path.join(keep, fn))

full = json.load(open(os.path.join(HERE, "raw", "jwgl", "schedule_normalized.json"), encoding="utf-8"))
weeks = {w["weekIndex"]: w for w in full["weeks"]}
sample_weeks = sorted(weeks)[:2]
out = {
    "meta": {"source": "jwgl.sdju.edu.cn /eams-door/api/v1/protal-schedule/getSchedules",
             "note": "脱敏样例：仅保留前 2 个教学周；完整数据在本地 raw/ 下，不入库"},
    "termStart": full["termStart"],
    "weeks": [weeks[w] for w in sample_weeks],
    "slots": full["slots"],
    "courses": full["courses"],
    "entryCount": 0,
    "entries": [],
}
for e in full["entries"]:
    if e["weekIndex"] in sample_weeks:
        out["entries"].append(e)
out["entryCount"] = len(out["entries"])
with open(os.path.join(HERE, "samples", "jwgl_schedule_sample.json"), "w", encoding="utf-8") as f:
    json.dump(out, f, ensure_ascii=False, indent=1)
print("sample entries:", out["entryCount"], "weeks:", sample_weeks, "termStart:", out["termStart"])
print("moved raw samples to", keep)