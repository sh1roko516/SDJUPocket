# SDJU 校外访问链路逆向笔记（CAS / aTrust / jwgl EAMS 课表）

> 实测时间：2026-10-21 晚（校外网络 + IPv6 出口）
> 结论 1：**课表不需要 aTrust**。CAS 换 `idToken` 直接调 jwgl 金智 EAMS 的 uniapp 接口。
> 结论 2：**aTrust 已完全打通（无二次认证）**。CAS -> `reportEnv` -> `authCheck` 三步登录，
> 之后 WebVPN 透明代理放行 card/ehall 等内网站点；校园卡余额/流水、宿舍电费查询均可纯 HTTP 拿到。
> 脚本：`tools/recon/atrust/`（可重复运行，`atrust_client.py` + `card_epay.py`）；本文所有请求/响应均已脱敏。

---

## 0. 结论速查

| 目标 | 状态 | 说明 |
| --- | --- | --- |
| 统一认证 CAS 自动登录 | ✅ 可用 | `POST https://authserver.sdju.edu.cn/lyuapServer/v1/tickets`，密码用**非标 jsbn RSA** 加密 |
| jwgl 金智 EAMS 课表 | ✅ 可用 | CAS -> eams-door -> `idToken` JWT -> `GET /eams-door/api/v1/protal-schedule/getSchedules` |
| 教学周起始日 / 节次时间 | ✅ 已推导 | 第1周 2026-09-14 起，18 周；5 个时段（见 §4.4） |
| aTrust 登录（CAS 通道） | ✅ 可用 | CAS ticket + `reportEnv` + `authCheck`；**没有二次认证**（§2.5） |
| aTrust 后站点（card/ehall/cwcx/...） | ✅ 可用 | verify -> `?sdpAppCode=` -> `sdp_app_session-443` cookie（§2.7） |
| 校园卡 card.sdju.edu.cn/epay | ✅ 可用 | 余额 18.20 元、交易流水 20 条/页、电费查询（§5） |
| 宿舍电费 | ⚠️ 接口就绪 | `POST /epay/electric_simple/queryelectricbill`，需用户房间号（§5.3） |
| zhhq.sdju.edu.cn | ❌ 无授权 | aTrust appList（162 个应用）不含 zhhq；宿舍用电在 epay 内 |
| 正方教务 xjwgl.sdju.edu.cn/jwglxt | ⚠️ 未验证 | 在 appList（`/sso/jziotlogin`），按 §2.7 应可访问；本轮未抓 |
| mportal 移动门户 | ✅ CAS 直连 | `https://mportal.sdju.edu.cn/` 302 到 CAS（不经过 aTrust），CAS ticket 即可换会话 |

---

## 1. 站点拓扑（实测 302 目标）

```text
xjwgl / ehall / card / zhhq .sdju.edu.cn  --302-->  https://atrust.sdju.edu.cn:443/controller/v1/public/verify?t=<JWT>
                                                    Server: Sangine（深信服网关）
mportal.sdju.edu.cn                       --302-->  https://authserver.sdju.edu.cn/authserver/login?service=https://mportal.sdju.edu.cn/
jwgl.sdju.edu.cn                          --302-->  https://jwgl.sdju.edu.cn/login   （金智 EAMS web 登录页，ssoLinkList=['/sso/login']）
epay.sdju.edu.cn / my.sdju.edu.cn                    DNS/TLS 无响应（校外不可达）
```

判断方法：`tools/recon/atrust/probe_hosts.sh`。凡 `Server: Sangine` + `Location: /controller/v1/public/verify` 即 aTrust 网关站点。

---

## 2. aTrust 2.0（atrust.sdju.edu.cn）——已完全打通（CAS + reportEnv + authCheck）

### 2.1 拦截 -> verify（带签名 JWT）

```http
GET https://xjwgl.sdju.edu.cn/jwglxt HTTP/1.1
--->
HTTP/1.1 302 Moved Temporarily
Server: Sangine
Location: https://atrust.sdju.edu.cn:443/controller/v1/public/verify?t=<JWT>
```

JWT 为 HS256，payload（`t` 的中间段 base64url 解码）：

```json
{
  "env": {"application": {"runtime": {
      "gateway_ip": "172.20.7.16",
      "browser": {"version": "curl", "name": "HTTP Library"},
      "client_ip": "139.227.130.64",
      "os": {"family": "UNKNOWN"}}}},
  "procHash": "NA",
  "timeout": 600,
  "xid": "bff5a9...f0c3",          // 网关侧待认证会话 id
  "iat": 1792586756,
  "returnURI": "https://xjwgl.sdju.edu.cn/jwglxt"
}
```

要点：`returnURI` 是登录成功后要回跳的原始 URL；`xid` 与 client_ip 绑定；600s 超时。

### 2.2 verify -> 门户登录页

```http
GET https://atrust.sdju.edu.cn:443/controller/v1/public/verify?t=<JWT>
--->
HTTP/1.1 302 Found
Location: /portal/shortcut.html?dest=%23%21%2Flogin&appUrl=<urlencode(returnURI)>&t=<JWT>
Set-Cookie: lang=zh-cn; Path=/; httponly; secure; Max-Age=604800
X-Server: aTrust
```

`/portal/shortcut.html` 是旧版门户壳，加载 `/portal/old/**` 脚本后自动跳统一认证（页面实测在 1.4s 内跳到 §3 的 CAS 登录页）。
新版应用中心是 `/portal/`（Vue3 SPA，`/portal/assets/*.js`）。

### 2.3 认证配置（登录方式）

```http
GET https://atrust.sdju.edu.cn/passport/v1/public/authConfig?mod=0
x-sdp-rid: <base64("atrust.sdju.edu.cn")>
```

```json
{"code":0,"message":"成功","data":{
  "firstAuth":["/passport/v1/public/casLogin?sfDomain=cas"],
  "defaultDomain":"local",
  "domains":["cas","local","shdjxyxnh.com","wechat"],
  "authServerInfoList":[
    {"loginDomain":"cas","authType":"auth/cas","loginUrl":"/passport/v1/public/casLogin?sfDomain=cas",
     "logoutUrl":"https://authserver.sdju.edu.cn/authserver/logout?service=..."},
    {"loginDomain":"local","authType":"auth/psw","loginUrl":"","logoutUrl":""}
  ],
  "pubKey":"C72341...CAF7",          // hex modulus（非标 jsbn RSA，见 2.6）
  "pubKeyExp":"65537",
  "antiReplayRand":"0584a4cd462ac76b",
  "clientVerifyCode":"<uuid>",
  "guid":"7f0f88...",
  "security":{"csrfToken":"<uuid>"},
  "portalProtocolKey":"dece18...",
  "antiMITMAttackData":{"enable":0,"antiMITMRequest":false,"devicePubKeyMod":"BEFF...","rsaCert":"MIIG..."}
  // 还有 clientInstallMode:"noUse"、certData、usbKeyData、appCenterConfig 等
}}
```

**关键**：`firstAuth` 是 CAS，即 aTrust 默认就走统一认证；本地密码 `auth/psw` 是备用。
响应还会设置 `sid / sid.sig / sid-legacy / straceid` 等 cookie（无会话时也会发一对临时 sid）。

### 2.4 CAS 回调（可直接用 CAS ticket）

```http
GET https://atrust.sdju.edu.cn:443/passport/v1/auth/cas?sfDomain=cas&ticket=ST-xxxx
```

- **无 ticket**：`400 Bad Request`。
- **伪 ticket**：`302 -> /portal/shortcut.html?dest=#!%2Fcommon_info&type=common_error&...`，body `{"code":75500000,"message":"获取关键信息失败..."}`（aTrust 调 CAS serviceValidate 失败）。
- **真 ticket**（CAS 登录 service 填该 URL）：`302` 到
  `/portal/shortcut.html?source=auth_cas&dest=%23%21%2Fservice&username=<学号>&data=<...>`，
  同时 **Set-Cookie：`sid`、`sid.sig`、`straceid`、`sdp_limit_auth_tag=secondary_auth`**。
  JSON body 里 `"nextService":"auth/authCheck"`、`"skipSecondaryAuthStatus":0`、`"skipSecondaryAuthTimeout":30`。

### 2.5 二次认证真相：本账号**没有**二次认证（重要修正 ✅）

> 上一轮结论「需要二次认证」是**误判**。`sdp_limit_auth_tag=secondary_auth` 只表示
> 「首认证已完成、网关会话尚未最终绑定」，**不是**账号策略要求第二因子。
> 补齐浏览器门户自动做的两步后，`authCheck.nextService` 为空，登录直接完成。

证据（`tools/recon/atrust/probe_secondary.py`，纯 requests）：

1. CAS 回调 302 的 `data` 参数是 `{"ticket":"<sid>_<ticket>","env":{"need":true,"timing":"pre-login"}}`。
   此时 sid cookie 已下发，但 `/controller/v1/user/appList` 仍 403、`totpInfo` 报「会话已过期」——**半登录态**。
2. 浏览器门户（`/portal/shortcut.html` + `shortcut_main.js`）在 `nextService=auth/authCheck` 时会自动：
   - `POST /controller/v1/public/reportEnv`：上报设备环境，**必须带 callback 的 data.ticket**
   - `GET  /passport/v1/auth/authCheck`：询问下一步认证方式
3. `authCheck` 返回（实测）：

```json
{"code":0,"data":{
  "sidTicket":"<sid>_<uuid>",
  "onlineInfo":{"username":"0000000000","displayName":"...","isOnline":true,"domain":"cas",
                "authType":"other","userId":"...","clientIp":"<ipv6>","loginTime":"2026-10-21 21:33:01",
                "alwaysOnline":false,"userInfo":{"phone":"189****7056","email":""}},
  "currentService":"auth/authCheck","nextService":"","userName":"0000000000","displayName":"..."}}
```

   **`nextService` 为空 ⇒ 没有二次认证，登录完成**。此时 `sdp_limit_auth_tag=secondary_auth`
   cookie 仍留在 jar 里（网关不清），但已不再拦截任何请求。
4. 随后 `appList` 200、card/ehall 正常放行。

**调用这些接口的硬性要求**（缺任一项，服务端直接回 400 空页，无错误信息）：

| 项 | 值 |
| --- | --- |
| query | `clientType=SDPBrowserClient&platform=Windows&lang=zh-CN`（所有 passport/controller 接口都要） |
| header `x-csrf-token` | `GET /passport/v1/public/authConfig?mod=1&clientType=...` 返回的 `data.security.csrfToken` |
| header `x-sdp-traceid` | 8 位随机 hex，**每次请求重新生成** |
| header `x-sdp-rid` | `base64("atrust.sdju.edu.cn")`（authConfig / reportEnv 必须；authCheck 可省） |
| header `Referer` | `https://atrust.sdju.edu.cn/portal/shortcut.html` |

> 排查提示：只拿 CAS ticket 直接 GET `/passport/v1/auth/authCheck` 会 **400**（请求校验失败），
> 这正是上一轮误判的根因——不是「需要短信」，是「少了两步 + 少了头」。

如果**将来别的账号**真的要求二次认证，`authCheck` 会返回 `nextService=auth/sms` 等，
对应接口（旧门户 `/portal/old/jssdk/shortcut_api.js` 已确认）：
`GET|POST /passport/v1/auth/enhancedSms?action=checkcode`（短信）、`/passport/v1/auth/sms`、
`/passport/v1/auth/smsCheckCode`、`/passport/v1/auth/totp`、`/passport/v1/auth/bindAuthDevice`
（信任设备）、`/passport/v1/auth/accessCheck`。那种情况下短信码必须用户输入，App 需要弹框；
**本账号不需要**。

**结论**：aTrust 可以纯 HTTP 自动登录，无需短信/人脸/设备指纹，也无需手动互操作。

### 2.6 备用：本地密码 API（`auth/psw`，未启用/未验证）

旧门户 JS 逆向（`/portal/old/jssdk/shortcut_api.js`）：

```
POST /passport/v1/auth/psw           (x-www-form-urlencoded)
headers: x-csrf-token: <authConfig.security.csrfToken>
         x-sdp-traceid: <32位随机>
fields:  username, password=<RSA(pwd + "_" + antiReplayRand)>, domain 等
```

密码加密 = jsbn `RSAKey.setPublic(pubKey, parseInt(pubKeyExp,10).toString(16))` 后按 **245 字符分段** RSA（PKCS#1 v1.5，jsbn rsa.js 风格）。
本账号 firstAuth 是 CAS，因此该接口未做登录实测。

### 2.7 WebVPN 访问规则（已验证 ✅）

网关是**透明反代 + 应用会话 cookie**，不需要 `/https/<base64>/` 之类路径重写，也不做域名映射：

1. 登录后直接请求原始内网 URL（如 `https://card.sdju.edu.cn/`）。
2. 网关 302 -> `https://atrust.sdju.edu.cn:443/controller/v1/public/verify?t=<JWT>`
   （JWT 的 `returnURI` 即原始 URL，`xid` 与 client_ip 绑定，600s 有效）。
3. 持 sid cookie 请求 verify -> 302 回 `https://<host>/?sdpAppCode=<uuid>&unitId=<sid 前半段>`。
4. 该响应下发
   `Set-Cookie: sdp_app_session-443=<加密串>; Path=/; Secure; HttpOnly`
   —— 这是**应用级** WebVPN 会话（每个站点一套），此后该站点请求直接透传。
   同时下发 `sdp_app_session-legacy-443`。
5. 业务系统自身的跳转照常跟随（例如 card 根域 301 -> `/epay/`）。

**要点**

- 不同站点各自一套 `sdp_app_session-*` cookie，互不通用；换站点会再走一次 verify。
- `sdpAppCode` 一次性，verify 后立刻被消费；重复使用会被重新挑战。
- 全链路一个 `requests.Session` 即可（cookie 按域名隔离，requests 自动处理）。
- 被代理页面会注入 `/sf-webproxy/api/vpn-config` + `/sf-webproxy/resource/web_proxy.js`；调 API 不需要它们。
- 原始 URL 不变，**不存在路径前缀/域名映射**；`epay.sdju.edu.cn` 这类内网域名不需要 DNS。

已验证站点：

| URL | 结果 |
| --- | --- |
| `https://card.sdju.edu.cn/` | 301 -> `http://card.sdju.edu.cn/epay/` -> 302 `https://card.sdju.edu.cn:443/epay/`（Spring CAS） |
| `https://card.sdju.edu.cn/epay/` | 200 一卡通电子平台 frameset（persontop / welcome / bottom） |
| `https://ehall.sdju.edu.cn/` | CAS 换票后 200「智慧校园融合门户」（wisedu 门户） |
| `https://zhhq.sdju.edu.cn/` | ❌ 不在本账号 aTrust 授权应用列表（appList 无 zhhq）；宿舍用电实际在 epay 内 |

### 2.8 授权应用列表（appList）

```http
GET /controller/v1/user/appList?clientType=SDPBrowserClient&platform=Windows&lang=zh-CN
headers: x-csrf-token / x-sdp-traceid / x-sdp-rid
```

返回 `data.appInfo[].apps[]`，字段 `name` / `accessModel`（`WEB` | `L3VPN`）/ `accessAddress` / `status`。
本账号共 **162** 个应用。校园相关入口：

| 应用 | 类型 | 地址 |
| --- | --- | --- |
| 校园一卡通系统 | WEB | `https://card.sdju.edu.cn` |
| 一站式办事大厅（融合门户） | WEB | `https://ehall.sdju.edu.cn` |
| 财务查询系统 | WEB | `https://cwcx.sdju.edu.cn:8088/ExternalLogin.aspx` |
| 教务管理系统 | WEB | `https://jwgl.sdju.edu.cn` |
| 教学综合管理信息服务平台 | WEB | `https://xjwgl.sdju.edu.cn/sso/jziotlogin` |
| 学生综合服务系统 | WEB | `https://xsfwpt.sdju.edu.cn` |

`accessModel=L3VPN` 的四层资源需要 Sangfor 客户端隧道，纯 HTTP 访问不了；
**`WEB` 类型全部可走 §2.7 的 WebVPN**。

---

## 3. 统一认证 CAS（authserver.sdju.edu.cn）——金智 lyuapServer

### 3.1 登录页与接口

- `GET https://authserver.sdju.edu.cn/authserver/login?service=<urlencoded service>`
  → 新版 SPA（`/assets/js/app.ded2e9901efacb0dcf26.js`、`vendor.d643123251e574b20c0f.js`），`window.locale.casName='/authserver'`。
- `GET /authserver/loginType` → JSON，含 `isVerifyCode:"1"`、`isVerifyCodeType:"1,2"`、`loginpage:"3"`、`isTwoVerify:"1"` 等。
- `GET /authserver/login/passError?loginAccount=<账号>` → `{"meta":{"success":true},"data":0}`（当前密码错误次数，0 表示干净）。
- `GET /authserver/kaptcha?uid=` → `{"uid":"<32hex>","kaptchaType":"1","content":"data:image/png;base64,...","timeout":300}`
  —— 100x25 的**算术验证码**（形如 `2 + 7 =`，随机颜色/极浅颜色，纯白底）。仅在密码错误次数达到阈值后弹出（本次实测被触发过一次，后由团队手动解掉，passError 归零）。
- `POST /authserver/lyuapServer/v1/tickets`（同义路径：`/authserver/v1/tickets`）：**真正的登录接口**。

### 3.2 登录请求（已实测成功）

```http
POST https://authserver.sdju.edu.cn/lyuapServer/v1/tickets HTTP/1.1
Content-Type: application/x-www-form-urlencoded
loginUserToken: <jsbn_RSA("lyasp" + 毫秒时间戳)>
loginToken: loginToken

username=<学号>&password=<jsbn_RSA(密码)>&service=<service>&loginType=0&id=&code=&otpcode=
```

成功响应：`{"meta":{"success":true,...},"tgt":"TGT-<id>-<hex>","ticket":"ST-<id>-<hex>"}`
失败响应示例：`{"meta":{...},"data":{"code":"PASSERROR","data":"...","userId":"<学号>"}}`
（`data.code` 取值：`PASSERROR` / `NOUSER` / `USERNOTONLY` / `USERLOCK` / `CODEFALSE`(验证码错) 等。）

然后用 ticket 落地 service 会话：

```http
GET <service>?ticket=ST-...       # 例如直接 GET 后 302 到业务页
```

### 3.3 密码加密：非标 jsbn RSA（关键坑）

从 `app.ded2e9901efacb0dcf26.js` 模块 31（`lyuapServer` 加密工具）逆出：

- 1024-bit 公钥，modulus hex 硬编码：`00b5eeb166e069920e80bebd1fea4829...d4eb1117e7b1`，指数 `010001`。
- `chunkSize = 2 * highestDigitIndex(modulus) = 126` 字节；`TAG = "lyasp"`。
- 明文按 `charCodeAt` 取字节，补 0 到 chunkSize 整数倍；每块按 **16-bit 小端**组装成大整数，直接 `pow(m, e, n)`（**没有 PKCS#1 v1.5 padding！**）。
- 输出小写 hex（每块 4 hex/16bit digit，多块用空格连接）。
- **不要用标准 PKCS#1 / base64 / 明文**：服务器只会回 `PASSERROR`（本次踩坑记录）。

可复用实现：`tools/recon/atrust/rsa_jsbn.py`（`jsbn_encrypt(text) -> hex`）、`tools/recon/atrust/cas_login.py`（`login()/exchange()`）。

### 3.4 CAS service 一览（实测/推断）

| service | 用途 | 结果 |
| --- | --- | --- |
| `https://jwgl.sdju.edu.cn/eams-door/jwt/cas/login?redirect_uri=https://jwgl.sdju.edu.cn/uniapp/index.html` | 教务 EAMS uniapp | ✅ idToken |
| `https://atrust.sdju.edu.cn:443/passport/v1/auth/cas?sfDomain=cas` | aTrust | ⚠️ 拿到 sid 但需二次认证 |
| `https://mportal.sdju.edu.cn/application/mobile/casLogin` | 移动门户 | ✅（团队已验证） |

---

## 4. jwgl 金智 EAMS uniapp（课表主链路）

### 4.1 换 idToken

```http
GET https://jwgl.sdju.edu.cn/eams-door/jwt/cas/login
      ?redirect_uri=https://jwgl.sdju.edu.cn/uniapp/index.html
      &ticket=ST-205831-7fb83792b1c74dfdbe027e45f647b9c8
--->
HTTP/1.1 302
Location: https://jwgl.sdju.edu.cn/uniapp/index.html?state=null&idToken=<JWT>
Set-Cookie: rememberMe=deleteMe; Path=/eams-door; Max-Age=0
```

`idToken` payload（HS256，服务端 `supwisdom` 签发）：

```json
{"iss":"supwisdom","exp":1792617473,"username":"0000000000"}
```

- 有效期实测 **约 8.3 小时**（`exp - now ≈ 30000s`；服务端签发的 TTL 约 30000 秒），过期重新 CAS 换即可。
- **不需要 Cookie**：把 idToken 放请求头即可（`rememberMe=deleteMe` 说明没有服务端 session）。

### 4.2 API 请求头（所有 eams-door 接口）

```http
GET https://jwgl.sdju.edu.cn/eams-door/api/v1/portal/home/user-info
Accept: application/json
X-Id-Token: <idToken>
X-FORWARD-ID-TOKEN: <idToken>
Authorization: JWTToken  <idToken>        # 两个空格！源码 "JWTToken  "+token
Origin: https://jwgl.sdju.edu.cn
Referer: https://jwgl.sdju.edu.cn/uniapp/index.html
```

响应 200：`{"result":0,"message":null,"data":{...}}`；未带 token 时被重定向/401。

### 4.3 已确认接口

| 接口 | 方法 | 说明 |
| --- | --- | --- |
| `/eams-door/api/v1/portal/home/user-info` | GET | 姓名/学号/身份，实测 ✅ |
| `/eams-door/api/v1/protal-schedule/getSchedules?date=YYYY-MM` | GET | **课表**，实测 ✅。带 `date=YYYY-MM` 返回**整学年** 215 天；不带参数只返回**今天±1天**（3 天），所以必须带 date |
| `/eams-door/api/v1/protal-schedule/getScheduleById?id=` | GET | 单条日程（uniapp 源码） |
| `/eams-door/api/v1/protal-schedule/saveSchedule / updateSchedule / deleteSchedule` | POST | 自定义日程（不调用） |
| `/eams-door/api/rest/mobile/v2/system/getResources` | GET | ❌ 404（该校未部署） |
| `/eams-door/api/proxy/service/api/rest/mobile/v2/sechedule/todaySchedules` | GET | ❌ 404（同上） |
| `/eams-door/v1/personalData/getMyECard / getMyBooks / getMailbox` | GET | ❌ 404（校园卡不走这里） |

uniapp 静态配置（`/uniapp/static/js/index.c0c950ea.js` 模块 e919）：
`BACKEND_DOMAIN_NAME=https://jwgl.sdju.edu.cn`、`myServiceBase=BACKEND+"/eams-door"`、`CAS_URL=https://jwgl.sdju.edu.cn/cas/login`。

### 4.4 课表 JSON 结构（实测 2026-10-21）

`GET /eams-door/api/v1/protal-schedule/getSchedules?date=2026-10` 返回 `{ "YYYY-MM-DD": [记录...] }`，
一次覆盖 **2026-05-01 ~ 2027-04-30** 共 215 个有数据的日期（含上一学期/暑期/下一学期）。
⚠️ `date` 参数必须带（任意 `YYYY-MM` 都返回同一整年数据）；不带参数只返回今天±1天。

单条课程记录：

```json
{
  "type": 1,
  "place": "临港校区 C教 C教114",
  "context": "思想道德与法治",
  "startTime": "08:10",
  "endTime": "09:40",
  "startTimeApp": 810,
  "endTimeApp": 940,
  "scheduleDate": "2026-10-22",
  "whatDay": "周四",
  "crossDay": null,
  "allDaySchedule": null,
  "weekIndex": 6,
  "remark": null,
  "customScheduleId": null,
  "weekIndex2Dates": "26年10月19日-26年10月25日",
  "currentWeekIndex": 0,
  "identification": true,
  "teachingWeek": true
}
```

- 非上课日也有记录：`type:0, context:null, startTime:null`（“教学周占位”）。**筛选条件：`context != null && startTime != null && type == 1`**。
- `weekIndex` 是**当前学期内的教学周序号**；`weekIndex2Dates` 是该周的日期区间（两位数年份 `26年09月14日-26年09月20日`）。
  ⚠️ 同一 `weekIndex` 在返回的整年数据里会出现两个不同学期（如 week 9 既有 26年04月27日 也有 26年11月09日），
  必须按“连续周区间”拼接才能确定当前学期：从包含今天的周开始，向前/向后找首尾相接（前一天/后一天）的同号相邻周。
- `teachingWeek:true` 表示教学周，false 为非教学周（假期）。

### 4.5 派生结论（2026 秋）

- 教学周起始日：**2026-09-14**（第 1 周周一），第 1~18 教学周，最后一周 2027-01-11~2027-01-17。
- 每日 5 个节次时段（90 分钟/节）：
  `08:10-09:40`、`10:00-11:30`、`12:30-14:00`、`14:20-15:50`、`17:30-19:05`。
- 本学期 13 门课、182 条课表记录（含 `高等数学A(1)`、`大学英语(1)`、`高级语言程序设计` 等）。
- 归一化结果示例：`tools/recon/atrust/samples/jwgl_schedule_sample.json`（脱敏，仅前 2 教学周）。

### 4.6 归一化算法（jwgl_schedule.py 已实现）

1. 遍历整年 day->records，收集所有记录（**含 type=0 占位**）的 `(weekIndex, weekIndex2Dates)` 还原教学周历；
2. 取包含今天的周为锚点，向前/向后按“日期首尾相接”扩展，得到当前学期的 `weekIndex -> [start,end]`（本学年即 1..18 周）；
3. 计算 `termStart = week1.start`；
4. 只保留落在这些周日期内的 `type==1 && context && startTime` 记录；
5. 输出：`{termStart, weeks[], slots[], courses[], entries[], byDate{}}`。

### 4.7 EAMS web 端（备用，未打通登录）

- `GET https://jwgl.sdju.edu.cn/` → 302 `/login`（金智 EAMS web 登录页，标题“登入页面”，JS 里有 `ssoLinkList = [{'entiry':'/sso/login'}]`）。
- `GET /eams/*`（如 `/eams/homeExt.action`、`/eams/courseTableForStd.action`）→ 302 `/sso/login`。
- 即 web 端也走统一认证 SSO（`/sso/login` 再跳 CAS）。若需要 web 端课表，可把 CAS service 指向 `https://jwgl.sdju.edu.cn/sso/login` 再抓 `/eams/` 经典接口；本次未验证，unapp API 已满足需求。

---

## 5. 校园卡 / 宿舍电费（card.sdju.edu.cn/epay，已打通 ✅）

### 5.1 登录链路

1. aTrust 登录（§2.5）后 `GET https://card.sdju.edu.cn/`：
   `302 verify` -> `302 /?sdpAppCode=<uuid>&unitId=<sid>`（下发 `sdp_app_session-443`）
   -> `302 /` -> `301 http://card.sdju.edu.cn/epay/` -> `302 https://card.sdju.edu.cn:443/epay/`
   -> `302 authserver CAS 登录页`。
2. **epay 走自己的 Spring CAS**：CAS 登录 service 填
   `https://card.sdju.edu.cn/epay/j_spring_cas_security_check`
   ⚠️ **不能带 `:443`**，否则 CAS 返回 `data.code=NOREGISTER`。
3. `GET <service>?ticket=ST-...` -> 200 frameset「一卡通电子平台」，登录完成。

> 全程复用同一个 `requests.Session`：aTrust sid + `sdp_app_session-443` + epay `JSESSIONID` + CAS cookie 共存。

### 5.2 页面与接口（Spring MVC + JSP，UTF-8）

| 路径 | 方法 | 说明 |
| --- | --- | --- |
| `/epay/index/persontop.jsp` | GET | 顶栏：姓名、`账号：0000000000 余额：18.2元` |
| `/epay/myepay/index` | GET | 我的首页：余额、我的应用（电费转账入口）、最近流水 |
| `/epay/consume/query?pageNo=1&tabNo=1` | GET | 交易记录 HTML，单页 20 条；tabNo 1..4 = 全部/未付款/成功/失败 |
| `/epay/consume/tradedetail?billno=<20位>` | GET | 单笔明细 |
| `/epay/myepay/loadnewnum` | POST | `{"waitpay":0,"waitdo":0,"warnnum":0}` |
| `/epay/electric_simple/load4electricindex` | GET | 电费转账页（账户余额 + 房间号输入） |
| `/epay/electric_simple/queryelectricbill` | POST | 查宿舍剩余电量（§5.3） |
| `/epay/electric_simple/load4paidelectricbill` | POST | 电费转账（**会扣钱，未调用**） |
| `/epay/j_spring_security_logout` | GET | 退出 |

**交易记录行字段**（HTML 表格，正则见 `card_epay.py:transactions`）：
`date`（YYYY.MM.DD）、`time`（HHMMSS）、`type`（POS消费/微信充值/…）、`billno`（交易号）、
`peer`（商户/对方）、`amount`（元）、`payway`（现金/…）、`status`（交易成功/…）。

实测 2026-10-21：余额 **18.20 元**，最近 20 笔（POS 消费 15~18 元、微信充值 20 元）。
脱敏样例：`tools/recon/atrust/samples/card_epay_sample.json`。

### 5.3 宿舍电费

```http
POST https://card.sdju.edu.cn/epay/electric_simple/queryelectricbill
Content-Type: application/x-www-form-urlencoded

sysid=1&roomNo=<房间号>
```

```json
{"retcode":0,"multiflag":false,
 "elecRoomData":[{"name":"<房间/表名>","elecode":"<电表编号>","restElecDegree":"<剩余电量>"}]}
```

- `retcode=0` 成功；`{"retcode":99,"retmsg":"查询电费系统失败"}` = 房间号不存在/格式不对。
- **房间号格式未确认**：页面由用户手填（页面无房间列表接口），本轮无有效房间号可测。
  拿到真实房间号后直接 `CardEpay(at).query_electric("xxx")` 即可，成功结构已按 JS 源码还原。
- 转账（未实现，避免误扣款）：`POST /epay/electric_simple/load4paidelectricbill`，
  表单 `elcsysid / roomNo / paidMoney / route`。

### 5.4 其它站点

- `zhhq.sdju.edu.cn` **不在**本账号 aTrust 授权应用列表（162 个应用里没有），宿舍用电统一在 epay 的电费转账里。
- `ehall.sdju.edu.cn`：CAS 换票（service=`https://ehall.sdju.edu.cn/`）后 200「智慧校园融合门户」（wisedu）。
- `epay.sdju.edu.cn` / `my.sdju.edu.cn` 是内网域名；校外不用直连，全部从 `card.sdju.edu.cn` 域走。
- **jwgl 的 idToken 不能跨站**（iss=supwisdom，仅 eams-door 认）；card/ehall 属 aTrust 体系，互不认。
- 流水没有独立 JSON API（服务端渲染 HTML），App 端需要 HTML 解析或自建后端代理。

---

## 6. Kotlin 移植注意事项

1. **HTTP**：OkHttp + CookieJar（CAS 需要 cookie：`JSESSIONID`/`CASTGC`，authserver 域；jwgl 不需要 cookie）。统一 30s 超时，可复用连接。
2. **TLS**：学校证书正常（本次脚本为省事关了校验；App 内不要关校验）。
3. **CAS 登录**（`cas_login.py` 对应实现）：
   - 先 `GET /authserver/login?service=...` 一次（拿会话 cookie/预热，非必需但稳妥）；
   - RSA：BigInteger(modulusHex,16) + e=65537，明文按 126 字节 chunk，16-bit 小端组块，`modPow`，输出小写 hex；不需要 padding；
   - `loginUserToken = jsbn_encrypt("lyasp" + System.currentTimeMillis())` 必须每次请求重新生成；
   - POST form-urlencoded 到 `/lyuapServer/v1/tickets`，解析 `tgt/ticket`；失败看 `data.code`。
4. **idToken 换发**：`GET <eams-door service>&ticket=ST-...` **禁止自动跟随重定向**（用 `followRedirects(false)`），从 `Location` 头里取 `idToken` 参数。实测 TTL ≈ 30000s（约 8.3h），建议按 exp 提前刷新。
5. **API 头**：三个都带上（`X-Id-Token`、`X-FORWARD-ID-TOKEN`、`Authorization: "JWTToken  "+token`）。
6. **课表**：一次 `getSchedules` 拿整年，本地按 §4.6 归一化；日期解析注意 `YY年MM月DD日`（两位年份 +2000）。
7. **缓存**：idToken、课表 JSON 建议本地缓存（课表每天最多变一次）；CAS 密码只在需要时使用，不落盘。
8. **错误码**：aTrust 侧 `code:0` 成功、`10000004` 未登录、`75500000` 会话失效/关键信息失败；jwgl 侧 `result:0` 成功。
9. **并发**：CAS 登录串行即可（单账号），避免并发刷新 idToken 导致闪断。

### 6.1 aTrust + 校园卡/电费（Kotlin 追加）

10. **登录顺序（必须）**：
    `CAS ticket -> GET /passport/v1/auth/cas -> 取 302 Location 的 data.ticket
     -> POST /controller/v1/public/reportEnv -> GET /passport/v1/auth/authCheck`
    缺 `reportEnv` 会一直是半登录态（appList 403），**这不是二次认证**。
11. **固定 query/header**（所有 passport/controller 接口）：
    `clientType=SDPBrowserClient&platform=Windows&lang=zh-CN`；
    `x-csrf-token`（authConfig `data.security.csrfToken`）、`x-sdp-traceid`（8 hex 随机）、
    `x-sdp-rid`（`Base64.encodeToString("atrust.sdju.edu.cn".toByteArray(), NO_WRAP)`）。
    少任一项服务端回 400 空页（无 JSON 错误，容易误判）。
12. **CookieJar**：OkHttp 默认 `CookieJar` 即可，但**必须按域名**保存：
    `atrust.sdju.edu.cn`（sid/sid.sig/sdp_limit_auth_tag）、
    `card.sdju.edu.cn`（sdp_app_session-443 / JSESSIONID）。
    别用全局 cookie 字符串，否则跨域串味。
13. **WebVPN**：登录后直接请求原始 URL（`https://card.sdju.edu.cn/`），
    开启 `followRedirects(true)` 让它自己跑 verify -> sdpAppCode -> 站点；
    **不要手拼 URL 前缀**，也没有域名映射。
    换站点会重新 verify，不需要额外状态。
14. **epay 登录**：CAS service 固定
    `https://card.sdju.edu.cn/epay/j_spring_cas_security_check`（无 `:443`！），
    拿 ticket 后 GET 该 URL（跟随重定向）即完成；然后再 GET `/epay/index/persontop.jsp` 取余额。
15. **解析**：epay 是 JSP 服务端渲染，**没有 JSON 流水接口**。
    - 余额：正则 `余额[：:]\\s*([\\d.]+)\\s*元`（persontop.jsp）
    - 流水：HTML 表格解析（每条 `<tr>` 内有 billno 链接 + 日期/商户/金额/状态），见 `card_epay.py` 的
      `_RE_*` 常量，可直接照搬成 Kotlin Regex。
    - 电费：`POST /epay/electric_simple/queryelectricbill` form `sysid=1&roomNo=xxx` -> JSON（可直接用 kotlinx.serialization）。
16. **会话复用/刷新**：aTrust sid 大约 30 分钟无操作会失效（`totpInfo` 报「会话已过期」）；
    失效时重跑整条登录链即可（CAS 密码只在内存用，不落盘）。
    `sdp_app_session-*` 与 sid 生命周期独立，sid 失效后需重新 verify。
17. **不能做的事**：`accessModel=L3VPN` 的资源（知网/实验平台等）走四层隧道，纯 HTTP 无法访问；
    `WEB` 类型才可以。

---

## 7. 安全 / 隐私

- 凭据**只放环境变量**（`SDJU_USER`/`SDJU_PASS`）或本机 `.env`（`.gitignore` 已忽略），绝不提交。
- `tools/recon/atrust/raw/` 是原始抓包/真实数据目录，已 gitignore；仓库里的 `samples/` 为脱敏样例。
- 本文所有 JWT/cookie/ticket/姓名/学号均已删除或替换为占位符。
- 验证码脚本仅用于“账号被风控要求验证码”时兜底，正常流程不需要。

---

## 8. 复现

```bash
export SDJU_USER=学号 SDJU_PASS=密码
cd tools/recon/atrust
python jwgl_schedule.py            # 课表：CAS -> idToken -> 归一化 JSON
python jwgl_cas_probe.py           # 只看 CAS -> eams-door 重定向链
python probe_hosts.sh              # 判断站点是直连/CAS 还是 aTrust 网关

# aTrust（已打通，无二次认证）
python atrust_client.py            # 登录 + 打印 onlineInfo；可带 URL 参数访问内网站点
python probe_secondary.py          # 打印 authCheck.nextService（应为空）自证无二次认证
python probe_atrust_session.py     # 同 atrust_client，打印完整在线信息
python probe_atrust_chain.py       # 打印 verify -> sdpAppCode -> sdp_app_session 链路
python card_epay.py                # 校园卡：余额 + 最近流水
python card_epay.py 6-101          # 再查房间 6-101 的剩余电量（房间号自填）

# 浏览器抓包排障（无头 Edge + CDP，node 运行）
node cdp_capture.mjs "https://atrust.sdju.edu.cn:443/passport/v1/auth/cas?sfDomain=cas&ticket=ST-..."
```

脚本清单与依赖见 `tools/recon/atrust/README.md`。