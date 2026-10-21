"""Probe aTrust session (obtained via CAS) against gated sites: verify chain."""
import json, os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import requests
from cas_login import login, UA

ATRUST_CB = "https://atrust.sdju.edu.cn:443/passport/v1/auth/cas?sfDomain=cas"
acc, pwd = os.environ["SDJU_USER"], os.environ["SDJU_PASS"]
s = requests.Session(); s.verify = False
s.headers.update({"User-Agent": UA})
out = login(acc, pwd, ATRUST_CB, session=s)
r = s.get(ATRUST_CB, params={"ticket": out["ticket"]}, allow_redirects=False, timeout=30)
print("cas cb:", r.status_code, "loc:", r.headers.get("Location", "")[:120])
print("cookies:", list(s.cookies.get_dict()))
# 1) check session endpoints
for path in ["/controller/v1/user/appList", "/passport/v1/user/totpInfo", "/passport/v1/user/getSsoConfigStatus"]:
    try:
        rr = s.get("https://atrust.sdju.edu.cn" + path, timeout=20)
        print(path, "->", rr.status_code, rr.text[:200].replace("\n"," "))
    except Exception as e:
        print(path, "ERR", e)
# 2) gated site chain
target = "https://card.sdju.edu.cn/"
cur = s.get(target, allow_redirects=False, timeout=20)
print("card:", cur.status_code, cur.headers.get("Location","")[:100])
for i in range(6):
    loc = cur.headers.get("Location")
    if not loc or cur.status_code not in (301,302,303,307,308):
        break
    if loc.startswith("/"):
        loc = "https://atrust.sdju.edu.cn" + loc
    cur = s.get(loc, allow_redirects=False, timeout=25)
    ct = cur.headers.get("Content-Type","")
    print("hop%d:" % i, cur.status_code, loc[:110], "->", (cur.headers.get("Location") or "")[:130], "|", ct, "|", cur.text[:150].replace("\n"," "))
print("final cookies:", s.cookies.get_dict())
json.dump(s.cookies.get_dict(), open("raw/atrust_cookies_probe.json","w"), indent=1)
