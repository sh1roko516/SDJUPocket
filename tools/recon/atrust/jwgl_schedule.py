"""SDJU jwgl (金智 EAMS uniapp) 课表抓取 —— 端到端可重复运行脚本.

链路（2026-10-21 实测）:
  CAS 登录 (authserver.sdju.edu.cn)  ->  ticket
  GET https://jwgl.sdju.edu.cn/eams-door/jwt/cas/login?redirect_uri=...&ticket=ST-...
      -> 302 https://jwgl.sdju.edu.cn/uniapp/index.html?state=null&idToken=<JWT>
  GET https://jwgl.sdju.edu.cn/eams-door/api/v1/protal-schedule/getSchedules?date=YYYY-MM
      headers: X-Id-Token / X-FORWARD-ID-TOKEN / Authorization: "JWTToken  <idToken>"
      -> {"YYYY-MM-DD": [ {context, place, startTime, endTime, weekIndex, weekIndex2Dates, ...} ]}
  该接口一次返回整学年 (2026-05-01 ~ 2027-04-30) 的数据。

用法:
  SDJU_USER=.. SDJU_PASS=.. python jwgl_schedule.py [--term fall|all] [--out FILE]
需要 SDJU_USER / SDJU_PASS 环境变量（不要写进文件）。
"""
import argparse
import datetime as dt
import json
import os
import re
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from jwgl_uniapp import (BASE, get_id_token, get_month_schedule, get_user_info,
                         new_session, api_headers)

HERE = os.path.dirname(os.path.abspath(__file__))
RANGE_RE = re.compile(r"(\d{2})年(\d{2})月(\d{2})日-(\d{2})年(\d{2})月(\d{2})日")


def parse_week_range(text):
    """"26年09月14日-26年09月20日" -> (date(2026,9,14), date(2026,9,20))"""
    if not text:
        return None
    m = RANGE_RE.search(text)
    if not m:
        return None
    y1, m1, d1, y2, m2, d2 = (int(x) for x in m.groups())
    y1 += 2000
    y2 += 2000
    return dt.date(y1, m1, d1), dt.date(y2, m2, d2)


def fetch_all_days(session, token, probe_month=None):
    """接口忽略 date 参数、直接返回整学年；仍按客户端行为带上 date。"""
    probe_month = probe_month or dt.date.today().strftime("%Y-%m")
    status, data = get_month_schedule(session, token, probe_month)
    if status != 200 or not isinstance(data, dict) or "result" in data:
        raise RuntimeError("schedule api failed: %s %s" % (status, json.dumps(data, ensure_ascii=False)[:500]))
    return data


def normalize(days, today=None):
    """把按天返回的原始字典整理为 {termStart, weeks, slots, courses, entries, byDate}."""
    today = today or dt.date.today()
    # 所有记录（含 type=0 的教学周空占位）都带 weekIndex/weekIndex2Dates，
    # 用它们还原教学周日历；只有带 context+startTime 的才是真实课程。
    all_records = [c for v in days.values() for c in (v or [])]
    week_ranges_src = [(c.get("weekIndex"), c.get("weekIndex2Dates")) for c in all_records]
    events = []
    for date_str, classes in days.items():
        for c in classes or []:
            if not c.get("context") or not c.get("startTime"):
                continue  # type=0 的空占位（教学周日期）
            events.append({
                "date": date_str,
                "weekday": c.get("whatDay"),
                "weekIndex": c.get("weekIndex"),
                "weekRange": c.get("weekIndex2Dates"),
                "start": c.get("startTime"),
                "end": c.get("endTime"),
                "course": c.get("context"),
                "place": c.get("place"),
                "type": c.get("type"),
                "remark": c.get("remark"),
            })
    # 收集 weekIndex -> 所有出现过的日期区间（同一周号在不同学年会出现多次）
    cands = {}
    for w, wr in week_ranges_src:
        rng = parse_week_range(wr)
        if rng and w is not None:
            cands.setdefault(w, set()).add(rng)
    weeks = {}
    if cands:
        # 找到包含 today 的周；找不到就取日期上最近的周
        cur_w = cur_rng = None
        for w, ranges in sorted(cands.items()):
            for r in ranges:
                if r[0] <= today <= r[1]:
                    cur_w, cur_rng = w, r
        if cur_w is None:
            cur_w = min(cands, key=lambda w: min(abs((r[0] - today).days) for r in cands[w]))
            cur_rng = min(cands[cur_w], key=lambda r: abs((r[0] - today).days))
        weeks[cur_w] = cur_rng
        # 向后拼接连续的教学周
        w, end = cur_w, cur_rng[1]
        while True:
            nxt = [(r) for r in cands.get(w + 1, set()) if r[0] == end + dt.timedelta(days=1)]
            if not nxt:
                break
            r = sorted(nxt)[0]
            weeks[w + 1] = r
            w, end = w + 1, r[1]
        # 向前拼接
        w, start = cur_w, cur_rng[0]
        while True:
            prv = [(r) for r in cands.get(w - 1, set()) if r[1] == start - dt.timedelta(days=1)]
            if not prv:
                break
            r = sorted(prv)[0]
            weeks[w - 1] = r
            w, start = w - 1, r[0]
    term_dates = set()
    weeks = {w: {"weekIndex": w, "start": wks[0].isoformat(), "end": wks[1].isoformat()}
             for w, wks in weeks.items()}
    for w, wks in weeks.items():
        d = dt.date.fromisoformat(wks["start"])
        until = dt.date.fromisoformat(wks["end"])
        while d <= until:
            term_dates.add(d.isoformat())
            d += dt.timedelta(days=1)
    term_events = [e for e in events if e["date"] in term_dates]
    term_events.sort(key=lambda e: (e["date"], e["start"]))
    slots = sorted({(e["start"], e["end"]) for e in term_events})
    by_date = {}
    for e in term_events:
        by_date.setdefault(e["date"], []).append(e)
    return {
        "termStart": min((w["start"] for w in weeks.values()), default=None),
        "weeks": [weeks[w] for w in sorted(weeks)],
        "slots": [{"start": a, "end": b} for a, b in slots],
        "courses": sorted({e["course"] for e in term_events}),
        "entryCount": len(term_events),
        "entries": term_events,
        "byDate": {k: v for k, v in sorted(by_date.items())},
    }


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--out", default=os.path.join(HERE, "raw", "jwgl", "schedule_normalized.json"))
    ap.add_argument("--raw-out", default=os.path.join(HERE, "raw", "jwgl", "schedule_raw.json"))
    ap.add_argument("--today", default=None, help="YYYY-MM-DD (测试用)")
    args = ap.parse_args()
    acc, pwd = os.environ.get("SDJU_USER"), os.environ.get("SDJU_PASS")
    if not acc or not pwd:
        sys.exit("set SDJU_USER / SDJU_PASS env vars")
    today = dt.date.fromisoformat(args.today) if args.today else dt.date.today()
    session = new_session()
    session, token, cas = get_id_token(acc, pwd)
    print("CAS ticket:", cas["ticket"])
    status, info = get_user_info(session, token)
    name = ((info.get("data") or {}).get("user") or {}).get("nameZh")
    account = (info.get("data") or {}).get("account")
    print("user-info:", status, name, account)
    days = fetch_all_days(session, token)
    print("raw days:", len(days))
    os.makedirs(os.path.dirname(args.raw_out), exist_ok=True)
    with open(args.raw_out, "w", encoding="utf-8") as f:
        json.dump(days, f, ensure_ascii=False, indent=1)
    out = normalize(days, today=today)
    out["meta"] = {"source": "jwgl.sdju.edu.cn eams-door protal-schedule", "fetchedAt": dt.datetime.now().isoformat(timespec="seconds")}
    os.makedirs(os.path.dirname(args.out), exist_ok=True)
    with open(args.out, "w", encoding="utf-8") as f:
        json.dump(out, f, ensure_ascii=False, indent=1)
    print("term start:", out["termStart"], "weeks:", len(out["weeks"]), "slots:", len(out["slots"]))
    print("courses:", out["courses"])
    print("entries:", out["entryCount"], "->", args.out)
    # 打印本周第一天
    cur = [w for w in out["weeks"] if w["start"] <= today.isoformat() <= w["end"]]
    if cur:
        w = cur[0]
        print("current week:", w["weekIndex"], w["start"], "~", w["end"])


if __name__ == "__main__":
    main()