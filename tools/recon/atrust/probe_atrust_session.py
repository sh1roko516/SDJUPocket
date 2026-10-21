"""Probe: CAS -> aTrust 完整登录（reportEnv + authCheck）并打印在线信息。

历史：上一轮此脚本只做到 CAS 回调就断言「需要二次认证」，是误判。
现在直接复用 atrust_client.ATrustClient 走完整流程。
"""
import json
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from atrust_client import ATrustClient

c = ATrustClient()
info = c.login(os.environ["SDJU_USER"], os.environ["SDJU_PASS"])
print("logged_in:", c.logged_in, "nextService:", repr(c.next_service))
print("onlineInfo:", json.dumps(
    {k: info.get(k) for k in ("username", "displayName", "domain", "authType",
                              "clientIp", "loginTime", "alwaysOnline", "userId")},
    ensure_ascii=False, indent=1))
print("userInfo:", json.dumps(info.get("userInfo") or {}, ensure_ascii=False))
print("sidTicket:", c.session_ticket)
print("cookies:", sorted(c.cookies()))
# 受保护站点
r = c.webvpn("https://card.sdju.edu.cn/")
print("card root ->", r.status_code, r.url[:120])
