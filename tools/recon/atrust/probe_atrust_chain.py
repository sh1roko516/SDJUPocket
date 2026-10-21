"""Probe: 登录后访问受保护站点，打印 verify -> sdpAppCode -> 应用会话的完整链路。"""
import os
import sys
import urllib.parse

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from atrust_client import ATrustClient

c = ATrustClient()
c.login(os.environ["SDJU_USER"], os.environ["SDJU_PASS"])
target = sys.argv[1] if len(sys.argv) > 1 else "https://card.sdju.edu.cn/"
cur = target
for i in range(8):
    r = c.s.get(cur, allow_redirects=False, timeout=30)
    loc = r.headers.get("Location")
    print("[%d] %s %s" % (i, r.status_code, cur[:120]))
    if loc:
        print("     ->", loc[:200])
    sc = r.headers.get("Set-Cookie")
    if sc:
        print("     set-cookie:", sc[:220])
    if r.status_code not in (301, 302, 303, 307, 308) or not loc:
        print("     body:", r.text[:300].replace("\n", " "))
        break
    cur = urllib.parse.urljoin(cur, loc)
print("cookies:", sorted(c.cookies()))
