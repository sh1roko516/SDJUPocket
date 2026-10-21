"""Probe: can a CAS login give an aTrust session that unlocks card/ehall/zhhq?"""
import json, os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import requests
from cas_login import login, UA

ATRUST_CB = "https://atrust.sdju.edu.cn:443/passport/v1/auth/cas?sfDomain=cas"
acc, pwd = os.environ["SDJU_USER"], os.environ["SDJU_PASS"]
s = requests.Session(); s.verify = False
s.headers.update({"User-Agent": UA})
out = login(acc, pwd, ATRUST_CB, session=s)
print("CAS ok ticket:", out["ticket"])
print("cookies before:", s.cookies.get_dict())
r = s.get(ATRUST_CB, params={"ticket": out["ticket"]}, allow_redirects=False, timeout=30)
print("atrust cb:", r.status_code, "loc:", r.headers.get("Location", "")[:200])
print("set-cookie:", r.headers.get("Set-Cookie"))
print("cookies:", s.cookies.get_dict())
print("body:", r.text[:300])
# follow a couple of hops
url = r.headers.get("Location")
for i in range(3):
    if not url: break
    if url.startswith("/"):
        url = "https://atrust.sdju.edu.cn" + url
    rr = s.get(url, allow_redirects=False, timeout=30)
    print("hop%d:" % i, rr.status_code, url[:120], "->", rr.headers.get("Location", "")[:160])
    url = rr.headers.get("Location")
print("cookies after:", s.cookies.get_dict())
# now try the gated sites with this session (cookies are per-domain, so also try bare)
for host in ["card.sdju.edu.cn", "ehall.sdju.edu.cn", "zhhq.sdju.edu.cn", "xjwgl.sdju.edu.cn"]:
    try:
        rr = s.get("https://%s/" % host, allow_redirects=False, timeout=20)
        print(host, "->", rr.status_code, (rr.headers.get("Location") or "")[:130])
    except Exception as e:
        print(host, "ERR", e)
