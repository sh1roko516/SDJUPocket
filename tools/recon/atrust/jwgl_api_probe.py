"""Probe jwgl (金智 EAMS uniapp) APIs with a CAS-issued idToken."""
import json, os, sys
from urllib.parse import urlparse, parse_qs, urljoin

sys.path.insert(0, r"I:\\SDJUPocket\\_recon\\cas")
import requests
from cas_login import login, pass_error, UA

SERVICE = ("https://jwgl.sdju.edu.cn/eams-door/jwt/cas/login"
           "?redirect_uri=https://jwgl.sdju.edu.cn/uniapp/index.html")
BASE = "https://jwgl.sdju.edu.cn"
OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "raw", "jwgl")
os.makedirs(OUT, exist_ok=True)


def get_id_token(session=None):
    acc, pwd = os.environ["SDJU_USER"], os.environ["SDJU_PASS"]
    s = session or requests.Session()
    s.verify = False
    s.headers.update({"User-Agent": UA})
    out = login(acc, pwd, SERVICE, session=s)
    r = s.get(SERVICE, params={"ticket": out["ticket"]}, allow_redirects=False, timeout=30)
    loc = r.headers.get("Location", "")
    print("door:", r.status_code, loc[:200])
    q = parse_qs(urlparse(loc).query)
    tok = q.get("idToken", [""])[0]
    if not tok:
        raise SystemExit("no idToken in %r" % loc)
    open(os.path.join(OUT, "idToken.txt"), "w").write(tok)
    return s, tok


def hdrs(tok, json_body=False):
    h = {
        "User-Agent": UA,
        "Accept": "application/json",
        "X-Id-Token": tok,
        "X-FORWARD-ID-TOKEN": tok,
        "Authorization": "JWTToken  " + tok,
    }
    if json_body:
        h["Content-Type"] = "application/json"
    return h


def call(s, name, method, path, tok, **kw):
    url = path if path.startswith("http") else BASE + path
    r = s.request(method, url, headers=hdrs(tok), timeout=30, **kw)
    print("[%s] %s %s -> %s %s" % (method, name, url, r.status_code, r.headers.get("Content-Type")))
    body = r.text
    open(os.path.join(OUT, name.replace("/", "_") + ".txt"), "w", encoding="utf-8").write(body)
    print("   ", body[:600].replace("\n", " "))
    return r


if __name__ == "__main__":
    s, tok = get_id_token()
    print("idToken:", tok[:80])
    call(s, "user-info", "GET", "/eams-door/api/v1/portal/home/user-info", tok)
    call(s, "resources", "GET", "/eams-door/api/rest/mobile/v2/system/getResources", tok)
    call(s, "mySchedule", "GET", "/eams-door/api/v1/protal-schedule/getSchedules", tok)
    call(s, "todaySchedules", "GET", "/eams-door/api/proxy/service/api/rest/mobile/v2/sechedule/todaySchedules", tok)
    call(s, "myinfo2", "GET", "/eams-door/api/v1/portal/home/user-info", tok)
