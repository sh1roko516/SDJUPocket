"""jwgl (金智 EAMS) uniapp helpers: CAS idToken + portal schedule API.

Verified live 2026-10-21:
  GET https://jwgl.sdju.edu.cn/eams-door/api/v1/protal-schedule/getSchedules?date=YYYY-MM
  headers: X-Id-Token / X-FORWARD-ID-TOKEN / Authorization: "JWTToken  <idToken>"
Returns a dict { "YYYY-MM-DD": [class, ...] } for the whole month.
"""
import json, os, sys
from urllib.parse import urlparse, parse_qs

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import requests
from cas_login import login, pass_error, UA

BASE = "https://jwgl.sdju.edu.cn"
SERVICE = ("https://jwgl.sdju.edu.cn/eams-door/jwt/cas/login"
           "?redirect_uri=https://jwgl.sdju.edu.cn/uniapp/index.html")
HERE = os.path.dirname(os.path.abspath(__file__))


def new_session():
    s = requests.Session()
    s.verify = False
    s.headers.update({"User-Agent": UA})
    return s


def get_id_token(account, password, session=None):
    s = session or new_session()
    out = login(account, password, SERVICE, session=s)
    r = s.get(SERVICE, params={"ticket": out["ticket"]}, allow_redirects=False, timeout=30)
    loc = r.headers.get("Location", "")
    tok = parse_qs(urlparse(loc).query).get("idToken", [""])[0]
    if not tok:
        raise RuntimeError("no idToken in redirect: %r" % loc)
    return s, tok, out


def api_headers(tok):
    return {
        "User-Agent": UA,
        "Accept": "application/json, text/plain, */*",
        "X-Id-Token": tok,
        "X-FORWARD-ID-TOKEN": tok,
        "Authorization": "JWTToken  " + tok,
        "Origin": BASE,
        "Referer": BASE + "/uniapp/index.html",
    }


def api_get(session, tok, path, params=None, timeout=30):
    r = session.get(BASE + path, headers=api_headers(tok), params=params or {}, timeout=timeout)
    try:
        return r.status_code, r.json()
    except Exception:
        return r.status_code, {"_raw": r.text[:2000]}


def get_month_schedule(session, tok, year_month):
    return api_get(session, tok, "/eams-door/api/v1/protal-schedule/getSchedules",
                   {"date": year_month})


def get_user_info(session, tok):
    return api_get(session, tok, "/eams-door/api/v1/portal/home/user-info")


def month_add(ym, delta):
    y, m = int(ym[:4]), int(ym[5:7])
    m += delta
    while m > 12:
        m -= 12; y += 1
    while m < 1:
        m += 12; y -= 1
    return "%04d-%02d" % (y, m)