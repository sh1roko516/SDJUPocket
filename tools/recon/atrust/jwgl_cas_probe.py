"""Probe: CAS ticket -> jwgl.sdju.edu.cn EAMS door -> uniapp session.

Run with SDJU_USER / SDJU_PASS in the environment (never commit them).
"""
import json, os, sys, hashlib

sys.path.insert(0, r"I:\\SDJUPocket\\_recon\\cas")
import requests
from cas_login import login, pass_error, UA

SERVICE = ("https://jwgl.sdju.edu.cn/eams-door/jwt/cas/login"
           "?redirect_uri=https://jwgl.sdju.edu.cn/uniapp/index.html")
OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "raw", "jwgl")
os.makedirs(OUT, exist_ok=True)


def dump(name, r, body=True):
    path = os.path.join(OUT, name)
    if body:
        open(path, "wb").write(r.content)
    print("  ->", r.status_code, r.headers.get("Content-Type"), len(r.content), "saved", name)


def hop(session, url, name, method="GET", allow_redirects=False, **kw):
    r = session.request(method, url, allow_redirects=allow_redirects, timeout=30, **kw)
    print("[%s] %s %s" % (method, r.status_code, url[:160]))
    loc = r.headers.get("Location")
    print("  Location:", loc)
    for k, v in r.headers.items():
        if k.lower() in ("set-cookie", "content-type", "x-powered-by", "server", "location"):
            print("  %s: %s" % (k, v[:300]))
    dump(name, r)
    return r


if __name__ == "__main__":
    acc = os.environ["SDJU_USER"]
    pwd = os.environ["SDJU_PASS"]
    s = requests.Session()
    s.verify = False
    s.headers.update({"User-Agent": UA})
    print("passError:", pass_error(s, acc))
    out = login(acc, pwd, SERVICE, session=s)
    print("TGT:", out["tgt"][:60])
    print("ticket:", out["ticket"])
    s2 = out["session"]
    # 1) land the ticket on the door
    r = hop(s2, SERVICE + "&ticket=" + out["ticket"], "door1.html")
    print("cookies:", s2.cookies.get_dict())
    # follow the chain manually up to 8 hops
    url = SERVICE + "&ticket=" + out["ticket"]
    cur = r
    for i in range(8):
        loc = cur.headers.get("Location")
        if not loc or cur.status_code not in (301, 302, 303, 307, 308):
            break
        if loc.startswith("/"):
            from urllib.parse import urljoin
            loc = urljoin(url, loc)
        url = loc
        cur = hop(s2, url, "hop%d.html" % i)
        print("cookies:", s2.cookies.get_dict())
    json.dump({c.name: c.value for c in s2.cookies}, open(os.path.join(OUT, "cookies.json"), "w"), indent=1)
    print("final:", cur.status_code, cur.url[:160])
