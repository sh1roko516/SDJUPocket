"""SDJU aTrust 2.0 纯 HTTP 客户端（登录 + WebVPN 代理 + 二次认证真相）。

前一轮（docs/API-NOTES-atrust.md §2.5）的结论「需要二次认证」是**误判**：
`sdp_limit_auth_tag=secondary_auth` 只是「登录流程尚未走完」的中间态。CAS 认证后必须补齐
浏览器门户会做的两步，网关才把账号置为 online：

  1) POST /controller/v1/public/reportEnv  {"ticket": <CAS 回调 data.ticket>, "deviceId": ...}
     —— 上报设备环境，服务端据此完成「首认证结果 -> 网关会话」的绑定
  2) GET  /passport/v1/auth/authCheck       —— 返回 {"nextService":"", "onlineInfo":{...}}
     nextService 为空 == 没有二次认证，登录完成；非空时才需要走 auth/sms 等增强认证

所有请求都要带 `clientType=SDPBrowserClient&platform=Windows&lang=zh-CN` 查询参数，
以及 `x-sdp-traceid`(8 hex) / `x-csrf-token`(authConfig.security.csrfToken) 头。

之后访问被网关保护的内网站点（card/zhhq/ehall/...）会自动 302 到
`/controller/v1/public/verify?t=<JWT>`，verify 凭 sid cookie 直接 302 回
`https://<host>/?sdpAppCode=<uuid>&unitId=<sid-unit>`，该响应下发
`sdp_app_session-443` cookie（AES 加密的 WebVPN 应用会话），之后该站点即可正常访问。
"""
import base64
import json
import os
import secrets
import sys
import urllib.parse

import requests

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from cas_login import login as cas_login, UA  # noqa: E402

ATRUST = "https://atrust.sdju.edu.cn"
CAS_CB = ATRUST + ":443/passport/v1/auth/cas?sfDomain=cas"
CLIENT_Q = "clientType=SDPBrowserClient&platform=Windows&lang=zh-CN"


class ATrustError(Exception):
    pass


class ATrustClient:
    """aTrust 2.0（Sangfor）纯 HTTP 会话。

    用法::

        c = ATrustClient()
        c.login(user, pwd)                  # CAS + reportEnv + authCheck
        r = c.webvpn("https://card.sdju.edu.cn/")   # 过 WebVPN 拿真实页面
    """

    def __init__(self, session=None, timeout=30):
        self.s = session or requests.Session()
        self.s.headers.update({"User-Agent": UA})
        self.timeout = timeout
        self.csrf = ""
        self.online = {}          # authCheck 返回的 onlineInfo
        self.device_id = "00" + secrets.token_hex(32)   # 与浏览器一致的 66 位十六进制
        self.logged_in = False

    # ---------- 小工具 ----------
    @staticmethod
    def _q() -> str:
        return CLIENT_Q

    @staticmethod
    def _hdrs(extra=None) -> dict:
        h = {
            "x-sdp-rid": base64.b64encode(b"atrust.sdju.edu.cn").decode(),
            "x-sdp-traceid": secrets.token_hex(4),
            "Accept": "application/json, text/plain, */*",
            "Referer": ATRUST + "/portal/shortcut.html",
        }
        if extra:
            h.update(extra)
        return h

    def _get(self, path, **kw):
        kw.setdefault("timeout", self.timeout)
        kw.setdefault("headers", self._hdrs())
        return self.s.get(ATRUST + path, **kw)

    def _post_json(self, path, payload):
        h = self._hdrs({"Content-Type": "application/json", "x-csrf-token": self.csrf})
        return self.s.post(ATRUST + path, headers=h,
                           data=json.dumps(payload), timeout=self.timeout)

    # ---------- 登录 ----------
    def auth_config(self):
        r = self._get("/passport/v1/public/authConfig?" + self._q() + "&mod=1")
        j = r.json()
        data = j.get("data") or {}
        self.csrf = ((data.get("security") or {}).get("csrfToken")
                     or self.csrf or "")
        return data

    def login(self, user=None, password=None):
        """完整登录：CAS ticket -> reportEnv -> authCheck。返回 onlineInfo。"""
        user = user or os.environ["SDJU_USER"]
        password = password or os.environ["SDJU_PASS"]
        self.auth_config()                       # 预热 + 拿 csrf
        out = cas_login(user, password, CAS_CB, session=self.s)
        r = self.s.get(CAS_CB, params={"ticket": out["ticket"]},
                       allow_redirects=False, timeout=self.timeout)
        loc = r.headers.get("Location")
        if not loc:
            raise ATrustError("CAS 回调没有 Location: %s %s" % (r.status_code, r.text[:200]))
        q = urllib.parse.parse_qs(urllib.parse.urlsplit(loc).query)
        data = json.loads(q["data"][0])           # {"ticket": "<sid>_<ticket>", "env": {...}}
        self.sid_ticket = data["ticket"]

        # 1) 上报环境（把 CAS 首认证结果绑到网关会话；缺这步 sid 只是半登录）
        env = {"ticket": self.sid_ticket,
               "deviceId": self.device_id,
               "env": {"endpoint": {"device_id": self.device_id,
                                     "device": {"type": "browser"}}}}
        rr = self._post_json("/controller/v1/public/reportEnv?" + self._q(), env)
        assert rr.status_code == 200, rr.text[:300]

        # 2) authCheck：确认还有没有 nextService（非空才需要增强/二次认证）
        ac = self._get("/passport/v1/auth/authCheck?" + self._q(),
                       headers=self._hdrs({"x-csrf-token": self.csrf}))
        j = ac.json()
        d = j.get("data") or {}
        self.next_service = d.get("nextService") or ""
        self.session_ticket = d.get("sidTicket")      # 网关会话 ticket（后续 /passport 接口可用）
        self.online = d.get("onlineInfo") or {}
        self.logged_in = j.get("code") == 0
        if not self.logged_in:
            raise ATrustError("authCheck 失败: %s" % ac.text[:300])
        return self.online

    # ---------- WebVPN 透明代理 ----------
    def webvpn(self, url, **kw):
        """访问被 aTrust 保护的内网 URL，自动完成 verify -> sdpAppCode 跳转，返回真实响应。

        依赖登录后的 sid cookie；verify 会下发对应站点的 sdp_app_session-443 cookie。
        """
        r = self.s.get(url, allow_redirects=True, timeout=kw.pop("timeout", self.timeout), **kw)
        return r

    def get(self, url, **kw):
        return self.webvpn(url, **kw)

    def cookies(self):
        return {c.name: c.value for c in self.s.cookies}


def _main():
    user = os.environ.get("SDJU_USER")
    pwd = os.environ.get("SDJU_PASS")
    c = ATrustClient()
    info = c.login(user, pwd)
    print("login ok:", json.dumps({k: info.get(k) for k in
          ("username", "displayName", "domain", "authType", "clientIp", "loginTime")},
          ensure_ascii=False))
    print("nextService:", repr(c.next_service))
    target = sys.argv[1] if len(sys.argv) > 1 else "https://card.sdju.edu.cn/"
    r = c.webvpn(target)
    print("webvpn ->", r.status_code, r.url, len(r.content))


if __name__ == "__main__":
    _main()
