# SDJU 统一认证（金智 lyuapServer CAS）自动登录。
# 来源：团队 CAS 逆向结论（_recon/cas/cas_login.py），此处 vendored 以便仓库自包含。
# 流程：POST https://authserver.sdju.edu.cn/lyuapServer/v1/tickets (form-urlencoded)
#       password = jsbn_encrypt(pwd)，header loginUserToken = jsbn_encrypt("lyasp"+ms)
#       -> {tgt, ticket}；再 GET <service>?ticket=<ticket> 落地会话。


"""SDJU 统一认证 (lyuapServer CAS) 自动登录。

- POST https://authserver.sdju.edu.cn/lyuapServer/v1/tickets  (form-urlencoded)
- 密码/反重放 token 使用非标 jsbn RSA（见 rsa_jsbn.jsbn_encrypt）
- 返回 {tgt, ticket}；ticket 用 service 落地成会话：GET service + ?ticket=
"""
import json, time, requests
from rsa_jsbn import jsbn_encrypt, TAG

AUTH = "https://authserver.sdju.edu.cn"
UA = ("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
      "(KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36")

class CasError(Exception):
    pass

def _headers():
    return {
        "User-Agent": UA,
        "Accept": "application/json, text/plain, */*",
        "Origin": AUTH,
        "Referer": AUTH + "/lyuapServer/login",
        "Content-Type": "application/x-www-form-urlencoded",
        "loginUserToken": jsbn_encrypt(TAG + str(int(time.time() * 1000))),
        "loginToken": "loginToken",
    }

def get_captcha(session=None):
    s = session or requests.Session()
    r = s.get(AUTH + "/lyuapServer/kaptcha", headers={"User-Agent": UA}, timeout=20)
    j = r.json()
    return j["uid"], j["content"]  # base64 data url

def pass_error(session, account):
    r = session.get(AUTH + "/lyuapServer/login/passError",
                    headers={"User-Agent": UA},
                    params={"loginAccount": account}, timeout=20)
    try:
        return r.json().get("data")
    except Exception:
        return None

def login(account, password, service, captcha_uid="", captcha_code="", session=None):
    s = session or requests.Session()
    body = {
        "username": account,
        "password": jsbn_encrypt(password),
        "service": service,
        "loginType": "0",
        "id": captcha_uid,
        "code": captcha_code,
        "otpcode": "",
    }
    r = s.post(AUTH + "/lyuapServer/v1/tickets", headers=_headers(), data=body, timeout=25)
    try:
        j = r.json()
    except Exception:
        raise CasError("非 JSON 响应: %s %s" % (r.status_code, r.text[:200]))
    if j.get("tgt") and j.get("ticket"):
        return {"tgt": j["tgt"], "ticket": j["ticket"], "session": s}
    data = j.get("data") or {}
    code = data.get("code") if isinstance(data, dict) else None
    raise CasError(json.dumps(j, ensure_ascii=False))

def exchange(ticket, service, session=None):
    """把 CAS ticket 落地为 service 会话（获取 Cookie）"""
    s = session or requests.Session()
    s.headers.update({"User-Agent": UA})
    r = s.get(service, params={"ticket": ticket}, allow_redirects=True, timeout=30)
    return s, r

if __name__ == "__main__":
    import os, sys
    acc = os.environ["SDJU_USER"]; pwd = os.environ["SDJU_PASS"]
    svc = sys.argv[1] if len(sys.argv) > 1 else "https://mportal.sdju.edu.cn/application/mobile/casLogin"
    s = requests.Session()
    print("passError:", pass_error(s, acc))
    try:
        out = login(acc, pwd, svc, session=s)
        print("OK tgt=", out["tgt"][:30], "ticket=", out["ticket"][:30])
        sess, resp = exchange(out["ticket"], svc, s)
        print("exchange ->", resp.status_code, resp.url, "cookies:", sess.cookies.get_dict())
    except CasError as e:
        print("FAIL:", e)