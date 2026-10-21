"""Probe: 二次认证到底是什么？（2026-10-21 结论：本账号没有二次认证）

流程：CAS ticket -> /passport/v1/auth/cas -> data.ticket
      -> POST /controller/v1/public/reportEnv（绑定设备）
      -> GET  /passport/v1/auth/authCheck（返回 nextService + onlineInfo）
nextService == "" 表示首认证即完成，无需 auth/sms / auth/totp / auth/bindAuthDevice。
"""
import json
import os
import sys
import urllib.parse

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import base64
import secrets

from atrust_client import ATRUST, CAS_CB, ATrustClient
from cas_login import login as cas_login


def main():
    user, pwd = os.environ["SDJU_USER"], os.environ["SDJU_PASS"]
    c = ATrustClient()
    c.auth_config()
    out = cas_login(user, pwd, CAS_CB, session=c.s)
    r = c.s.get(CAS_CB, params={"ticket": out["ticket"]}, allow_redirects=False)
    loc = r.headers.get("Location", "")
    q = urllib.parse.parse_qs(urllib.parse.urlsplit(loc).query)
    print("callback data:", q.get("data", [""])[0][:200])
    print("callback nextService:", q.get("nextService"))
    data = json.loads(q["data"][0])
    env = {"ticket": data["ticket"], "deviceId": c.device_id,
           "env": {"endpoint": {"device_id": c.device_id,
                                "device": {"type": "browser"}}}}
    rr = c._post_json("/controller/v1/public/reportEnv?" + c._q(), env)
    print("reportEnv:", rr.status_code, rr.text[:120])
    ac = c._get("/passport/v1/auth/authCheck?" + c._q(),
                headers=c._hdrs({"x-csrf-token": c.csrf}))
    j = ac.json()
    d = j.get("data") or {}
    print("authCheck code:", j.get("code"))
    print("authCheck nextService:", repr(d.get("nextService")))
    print("onlineInfo:", json.dumps({k: (d.get("onlineInfo") or {}).get(k) for k in
          ("username", "displayName", "authType", "domain", "loginTime", "clientIp")},
          ensure_ascii=False))
    print("nextServiceList:", d.get("nextServiceList"))
    print()
    print("=> 没有二次认证。sdp_limit_auth_tag=secondary_auth 只是登录未走完的中间态。")


if __name__ == "__main__":
    main()
