# SDJU 校外访问链路逆向笔记（CAS / aTrust / jwgl EAMS 课表）

> 实测时间：2026-10-21 晚（校外网络，客户端公网 IP 139.227.130.64）
> 结论：**课表不需要 aTrust**。用统一认证 CAS 拿 `idToken` 直接调 jwgl 金智 EAMS 的 uniapp 接口即可。
> aTrust 是 ehall/card/zhhq/正方 等站点的网关，CAS 可登入但账号被要求二次认证，纯脚本暂不可用。
> 脚本：`tools/recon/atrust/`（可重复运行）；本文所有请求/响应均已脱敏。

---

## 0. 结论速查

| 目标 | 状态 | 说明 |
| --- | --- | --- |
| 统一认证 CAS 自动登录 | ✅ 可用 | `POST https://authserver.sdju.edu.cn/lyuapServer/v1/tickets`，密码用**非标 jsbn RSA** 加密 |
| jwgl 金智 EAMS 课表 | ✅ 可用 | CAS -> eams-door -> `idToken` JWT -> `GET /eams-door/api/v1/protal-schedule/getSchedules` |
| 教学周起始日 / 节次时间 | ✅ 已推导 | 第1周 2026-09-14 起，18 周；5 个时段（见 §4.4） |
| aTrust 登录（CAS 通道） | ⚠️ 半通 | CAS ticket 被接受、发 sid cookie，但 `sdp_limit_auth_tag=secondary_auth`，需二次认证 |
| aTrust 后站点（ehall/card/zhhq/xjwgl 正方） | ❌ 未通 | 全部 302 到 aTrust verify；无二次认证会死循环 |
| 正方教务 xjwgl.sdju.edu.cn/jwglxt | ❌ 未通 | 校外被 aTrust 拦截（302 verify）；本次未继续 |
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

## 2. aTrust 2.0（atrust.sdju.edu.cn）——认证链已摸清，卡在二次认证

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

### 2.5 为什么 aTrust 这条路纯脚本走不通（当前账号）

拿到 sid 后再访问受保护接口/站点：

```http
GET /controller/v1/user/appList
-> 403 {"code":10000004,"message":"ERR_PERMISSION_DENIED: not logged in"}
GET /passport/v1/user/totpInfo
-> 200 {"code":75500000,"message":"会话已过期，请刷新后重试"}
GET https://card.sdju.edu.cn/
-> 302 /controller/v1/public/verify?t=<新JWT> -> /portal/shortcut.html?dest=#!%2Flogin&appUrl=https%3A%2F%2Fcard.sdju.edu.cn%2F ...
```

原因：`sdp_limit_auth_tag=secondary_auth` + `nextService=auth/authCheck` 表示**需要二次认证**（短信/OTP/受信设备等）。
在完成二次认证前，网关不会给受保护站点放行，verify 会重新回到登录页（死循环）。
二次认证入口在旧门户 JS 里可见：`/passport/v1/auth/enhancedSms`、`/passport/v1/auth/sms?action=sendsms`、`/passport/v1/auth/smsCheckCode`、`/passport/v1/auth/bindAuthDevice`。

**结论**：aTrust 通道不是“密码加密难”，而是“账号策略要求二次认证”。若后续要打通校园卡/ehall，需要：
1) 二次认证走短信（需要手机在手/能读短信，纯脚本不现实），或
2) 首次手动完成受信设备绑定后复用 cookie（cookie 有 httponly+签名，且会轮换 sid），或
3) 走 mportal 的 CAS 直连会话（不经过 aTrust）。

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

### 2.7 WebVPN / Web 代理形态

- 网关拦截是**透明反代**：原始 URL（如 `https://card.sdju.edu.cn/`）不变，由 Sangine 网关决定放行/挑战，不存在必须手拼的 `/https/<base64>/` 前缀（本次未观测到路径映射式 URL）。
- 被代理页面会被注入 `/sf-webproxy/api/vpn-config` 与 `/sf-webproxy/resource/web_proxy.js`（aTrust 的 web 代理资源）。注意：**jwgl 的 uniapp 页面也引用了这两个路径**，即使不经 aTrust 也能直连（说明该页面模板面向“被代理”场景，但直连可用）。
- 结论：aTrust 放行后直接访问原始内网 URL 即可；不需要构造特殊前缀。当前受阻点是二次认证而非 URL 形式。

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

## 5. 其它站点与备选（给后续校园卡/电费）

- `ehall / card / zhhq / xjwgl`：**全部 aTrust 网关站点**（Server: Sangine，302 verify）。没有 aTrust 完整会话（需二次认证）就无法访问。
- `mportal.sdju.edu.cn`：CAS 直连（不经过 aTrust）。CAS ticket 换会话后可调用门户接口（团队已验证 `/application/mobile/dada/getDadaQrcode`、`/application/mobile/getMobileCasUser`）。校园卡/电费优先走 mportal 自己的接口。
- **jwgl 的 idToken 不能跨站使用**：它是 eams-door 后端 JWT（iss=supwisdom，仅 jwgl 网关认），card/ehall 属于 aTrust 体系，二者互不认。实测用 jwgl idToken 调 personalData/ecard 接口均 404（该校未部署），故“校园卡走 jwgl idToken”不可行。
- 电费/充值类域名 `epay.sdju.edu.cn` / `my.sdju.edu.cn` **校外 DNS 解析超时（NAT 内网域名）**，curl 报 `Could not resolve host`；必须经 aTrust 或校内 DNS/网络，纯校外脚本无解。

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
python jwgl_schedule.py            # 主流程：CAS -> idToken -> 课表 -> 归一化
python jwgl_cas_probe.py           # 只看 CAS -> eams-door 重定向链
python probe_hosts.sh              # 站点是否 aTrust 网关
# aTrust 实验（可选）：
python probe_atrust_session.py     # CAS ticket 换 aTrust sid，观察 secondary_auth
```

脚本清单与依赖见 `tools/recon/atrust/README.md`。