"""SDJU 校园卡 / 宿舍电费（card.sdju.edu.cn/epay）纯 HTTP 客户端。

前置：ATrustClient.login() 打通零信任网关；本模块再走 epay 自己的 Spring CAS SSO。

链路（实测 2026-10-21）::

    GET  https://card.sdju.edu.cn/            -> 302 verify -> 302 /?sdpAppCode=...&unitId=...
                                              -> 下发 sdp_app_session-443 cookie
    GET  https://card.sdju.edu.cn/epay/       -> 302 authserver CAS -> 登录页
    POST CAS /lyuapServer/v1/tickets  service=https://card.sdju.edu.cn/epay/j_spring_cas_security_check
    GET  .../j_spring_cas_security_check?ticket=ST-...   -> 200 frameset（登录完成）

页面（Spring MVC + JSP，UTF-8）：
    /epay/index/persontop.jsp            账号、余额（"账户余额：18.20元"）
    /epay/myepay/index                   我的首页：余额、最近流水、电费入口
    /epay/consume/query?pageNo=1&tabNo=1 交易记录（tabNo 1..4 = 全部/未付款/成功/失败）
    /epay/consume/tradedetail?billno=... 单笔明细
    /epay/electric_simple/load4electricindex   电费转账页（余额 + 房间号输入）
    POST /epay/electric_simple/queryelectricbill  sysid=1&roomNo=<房间号> -> 剩余电量 JSON
    POST /epay/electric_simple/load4paidelectricbill  电费转账（会扣钱，未调用）
"""
import json
import os
import re
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

from atrust_client import ATrustClient  # noqa: E402
from cas_login import login as cas_login  # noqa: E402

CARD = "https://card.sdju.edu.cn"
EPAY_CAS = CARD + "/epay/j_spring_cas_security_check"   # 不能带 :443，否则 CAS 返回 NOREGISTER


class EpayError(Exception):
    pass


class CardEpay:
    """校园卡电子平台（epay）客户端。需传入已登录的 ATrustClient。"""

    def __init__(self, atrust):
        self.at = atrust
        self.s = atrust.s
        self.ready = False

    # ---------- 登录 ----------
    def login(self, user=None, password=None):
        user = user or os.environ["SDJU_USER"]
        password = password or os.environ["SDJU_PASS"]
        if not self.at.logged_in:
            self.at.login(user, password)
        # 1) 过一次 card 根域，让 aTrust 下发 sdp_app_session-443
        self.at.webvpn(CARD + "/")
        # 2) epay 自己的 CAS SSO
        out = cas_login(user, password, EPAY_CAS, session=self.s)
        r = self.s.get(EPAY_CAS, params={"ticket": out["ticket"]},
                       allow_redirects=True, timeout=self.at.timeout)
        if r.status_code != 200:
            raise EpayError("epay CAS 落地失败: %s %s" % (r.status_code, r.url))
        self.ready = True
        return self

    def _text(self, path, **kw):
        r = self.s.get(CARD + path, timeout=self.at.timeout, **kw)
        r.encoding = "utf-8"
        return r

    # ---------- 余额 ----------
    def balance(self):
        """返回 {'account': '0000000000', 'balance': 18.2, 'raw': '18.20'}（单位：元）"""
        t = self._text("/epay/index/persontop.jsp").text
        m = re.search(r"余额[：:]\s*([\d.]+)\s*元", t)
        acc = re.search(r"账号[：:]\s*(\d+)", t)
        if not m:
            # 退路：电费页同样有账户余额
            t2 = self._text("/epay/electric_simple/load4electricindex").text
            m = re.search(r"账户余额[：:]\s*([\d.]+)", t2)
            acc = acc or re.search(r"转账账户[：:]\s*<[^>]*>\s*(\d+)", t2)
        if not m:
            raise EpayError("未找到余额字段（页面结构可能变化）")
        raw = m.group(1)
        return {"account": acc.group(1) if acc else None,
                "balance": float(raw), "raw": raw}

    # ---------- 交易流水 ----------
    _RE_DATE = re.compile(r"<div>\s*(\d{4}\.\d{2}\.\d{2})\s*</div>")
    _RE_TIME = re.compile(r'<div class="span_2">\s*(\d{4,6})\s*</div>')
    _RE_LINK = re.compile(r'<a href="/epay/consume/tradedetail\?billno=(\d+)"[^>]*class="span_1">([^<]*)</a>')
    _RE_PEER = re.compile(r"<td>&nbsp;([^<]*)</td>")
    _RE_AMT = re.compile(r"<td>&nbsp;\s*(\d+\.\d+)")
    _RE_PAY = re.compile(r'<td width="8%">&nbsp;\s*([^<]*)</td>')
    _RE_ST = re.compile(r'<span class="label [^"]*">\s*([^<]*?)\s*</span>')

    def transactions(self, page=1, tab=1):
        """交易记录。tab: 1=全部 2=未付款 3=成功 4=失败。返回 dict 列表。"""
        t = self._text("/epay/consume/query", params={"pageNo": page, "tabNo": tab}).text
        out = []
        for block in re.split(r"<tr>", t)[1:]:
            link = self._RE_LINK.search(block)
            if not link:
                continue
            billno, name = link.group(1), (link.group(2) or "").strip()
            date = self._RE_DATE.search(block)
            tm = self._RE_TIME.search(block)
            amt = self._RE_AMT.search(block)
            peer = self._RE_PEER.search(block)
            pay = self._RE_PAY.search(block)
            st = self._RE_ST.search(block)
            if not (date and amt):
                continue
            out.append({
                "date": date.group(1), "time": (tm.group(1).zfill(6) if tm else ""),
                "billno": billno, "type": name,
                "peer": (peer.group(1) or "").strip() if peer else "",
                "amount": float(amt.group(1)),
                "payway": (pay.group(1) or "").strip() if pay else "",
                "status": (st.group(1) or "").strip() if st else "",
            })
            if len(out) >= 100:
                break
        return out

    def trade_detail(self, billno):
        return self._text("/epay/consume/tradedetail", params={"billno": billno}).text

    # ---------- 宿舍电费 ----------
    def electric_index(self):
        return self._text("/epay/electric_simple/load4electricindex").text

    def query_electric(self, room_no, sysid=1):
        """查宿舍剩余电量。

        POST /epay/electric_simple/queryelectricbill  sysid=<1>&roomNo=<房间号>
        -> {"retcode":0, "multiflag":..., "elecRoomData":[{"name","elecode","restElecDegree"}]}
        房间号由用户提供（页面手填，格式待确认）；未知房间 retcode=99 "查询电费系统失败"。
        """
        r = self.s.post(CARD + "/epay/electric_simple/queryelectricbill",
                        data={"sysid": str(sysid), "roomNo": str(room_no)},
                        timeout=self.at.timeout)
        try:
            return r.json()
        except Exception:
            raise EpayError("electric 返回非 JSON: %s %s" % (r.status_code, r.text[:200]))


def _main():
    at = ATrustClient()
    at.login(os.environ.get("SDJU_USER"), os.environ.get("SDJU_PASS"))
    ep = CardEpay(at).login(os.environ.get("SDJU_USER"), os.environ.get("SDJU_PASS"))
    print("balance:", ep.balance())
    txs = ep.transactions(page=1, tab=1)
    print("transactions:", len(txs))
    for x in txs[:5]:
        print("  ", x["date"], x["time"], x["type"], x["peer"], x["amount"], x["status"])
    if len(sys.argv) > 1:
        print("electric:", ep.query_electric(sys.argv[1]))


if __name__ == "__main__":
    _main()
