# 宿舍电费接口（电机一卡通 · 电控缴费）— ProxyPin 抓包 + LSPosed 模块实证

> 2026-10-22 通过 ProxyPin（Android，SSL 拦截）抓取真实请求。
> 入口：微信小程序 **「电机一卡通」（appid `wxb6d22f922f37b35a`）→ 卡务中心 → 电费缴纳**。
> 账号：0000000000；房间号：122214（22 号公寓 214）。
>
> 2026-10-22 21:02 已由内嵌 LSPosed 模块从该小程序的 `getStorageSync("token")` 捕获真实 JWT，
> 真机验证覆盖剩余电量、昨日用电及预计可用天数。

## 1. 请求鉴权

所有 `/openservice/miniprogram/*` 需要头：

```
sw-authorization: Bearer <JWT>
```

JWT（HS512）示例 payload（已脱敏，只保留结构）：
```json
{"iss":"com.supwisdom","exp":<iat+7200>,"sub":"<学号>","aud":"<学号>",
 "nbf":<iat>,"iat":<iat>,"jti":"<时间戳>"}
}
```

- 有效期 **2 小时**（exp = iat + 7200）
- token 只能由 `POST /openservice/wechatauth/token` 用 **微信 wx.login code** 换取：
  - 传空 → `{"retcode":"1","retmsg":"must not be blank"}`
  - 传 CAS ticket → `{"retcode":"1","retmsg":"请求微信平台失败"}`
  - CAS 会话（JSESSIONID）调 miniprogram 接口一律 403
- 结论：**纯第三方 App 无法自动获取该 token**（必须微信登录态）。

## 2. 剩余电量

```
POST https://xncard.sdju.edu.cn/openservice/miniprogram/queryroominfo
Content-Type: application/json
{"elcsysid":"1","areaid":"1","roomid":"122214","buildid":"1"}
```

响应：
```json
{"retcode":"0","retmsg":"成功","data":{"retcode":0,"retmsg":"success",
 "elcsysid":1,"areaId":"1","buiId":"58","roomId":"982","roomName":"122214",
 "restElecDegree":136.2802734375,"rest":0.0}}
```

字段：`roomName`=房间号，`restElecDegree`=**剩余电量（度）**，`roomId/buiId`=内部 ID。

## 3. 电量流水（每日用电）

```
POST https://xncard.sdju.edu.cn/openservice/miniprogram/elecflow/list
{"startdate":"20261001","enddate":"20261031","pageno":1,"pagesize":20,"ssdm":"22#214"}
```

响应：
```json
{"retcode":"0","retmsg":"查询成功","data":{"pageNo":1,"pageSize":20,"totalCount":21,"list":[
 {"ssdm":"22#214","jlsj":"2026-10-21 09:25:00","zdl":"5995.18017578125",
  "yydl":"5858.89990234375","tstamp":"2026-10-21 23:50:03","yestdayusage":"12.83007812500"}]}}
```

字段：`jlsj`=抄表时间，`zdl`=总电量读数，`yydl`=已用电量读数，`yestdayusage`=**抄表日前一天的用电量（度）**，`ssdm`=楼栋#房间（如 `22#214`）。

上例中的 12.83 度属于 10 月 20 日，136.28 度余额属于 10 月 21 日。流水按抄表月请求，本地库与备份保留原始抄表日期。读取时将用量归到前一自然日，月初第一笔用量计入上个月末。余额和更新时间不偏移。

## 4. 其它可用接口（同 token）

| 接口 | 说明 |
|---|---|
| `/miniprogram/accountinfo` | 一卡通账户信息（余额等，1582B 响应） |
| `/miniprogram/queryelcsystem` | 电控系统列表（elcsysid） |
| `/miniprogram/querydistricts` / `queryarea` / `querybuilds` / `queryfloors` / `queryrooms` | 区域/楼栋/楼层/房间级联 |
| `/miniprogram/popUpMessage`、`wxlayout`、`userKeyConfig`、`offlineUserKeyMeta` | 小程序配置/消息 |
| `GET /attendance/auth/isDisplay?stuempNo=<学号>` | 考勤入口开关 |

## 5. 对 App 的含义

- 电费数据**可得但需微信登录态**，第三方 App 无法静默续期（token 2h）。
- 可行方案：
  - A) App 内「去微信小程序查看」深链跳转（`weixin://` 或 URL Link），零维护；
  - B) root 设备读取微信小程序缓存的 token（仅 root 用户，且需处理 2h 过期）；
  - C) 放弃该数据源，保留 epay 电费作为备用（当前该房间无数据）。
- 数据解析与图表逻辑可先按 §2/§3 的字段实现，token 获取方式确定后即可接通。
## 6. LSPosed 模块 -> App 的桥接（M9b，2026-10-22 实现）

模块 hook 微信 appbrand 进程（`com.tencent.mm`）拿到 `wx.login` code（或直接截获 token）后，
通过显式广播发给本 App；App 侧 `ElecCredentialReceiver` 验签后换 JWT、调用 §2/§3 接口。

### 广播契约

| 项 | 值 |
| --- | --- |
| Action（凭据） | `com.sh1roko.sdjupocket.ACTION_ELEC_CREDENTIAL` |
| Action（心跳） | `com.sh1roko.sdjupocket.ACTION_ELEC_MODULE_READY` |
| 投递方式 | `Intent.setPackage("com.sh1roko.sdjupocket")` + `sendBroadcast`（模块在微信进程，App receiver exported=true） |
| extras | `payload`（JSON：`{"code":"..","token":"..","ts":<ms>}`）+ `sig`（HMAC hex）；也兼容扁平 extras `code/token/ts/sig` |
| 签名 | `canonical = "code=<code>&token=<token>&ts=<ts>"`；`sig = lowercaseHex(HMAC-SHA256("SDJU_POCKET_ELEC_V1", canonical))` |
| 防重放 | `ts` 毫秒、10 分钟窗口、同一 action 的 ts 必须严格递增（模块侧 `nextTs()` 保证） |
| 心跳语义 | appbrand 进程加载模块时发一次；App 记录时间，5 分钟内认为模块已激活 |

### App 侧行为

- 收到 `code` -> POST `/openservice/wechatauth/token` 换 JWT（2h）并保存（`ElecTokenStore`）；
- 有 JWT -> `queryroominfo` + `elecflow/list`（当前月 + 前两个月）-> 写 `elec_reading` / `balance_snapshot`；
- 更早的月份由 `ElecHistoryBackfill` 在后台逐月补全（同一天逐月请求，进度按账号和房间保存）；
  抄表记录里的 `zdl - yydl` 就是当时的剩余电量（与 `queryroominfo` 的 `restElecDegree` 一致，
  §3 样例 5995.18 − 5858.90 = 136.28），所以历史记录每天都能带余额；最近一条与接口返回对不上时才不信任读数；
- 无 JWT/模块未激活 -> 回落到 aTrust/epay 电费数据源；两者都无 -> 空态并提示启用模块；
- JWT 过期 -> 页面提示「令牌已过期，点此打开 i电机 刷新」，微信打开小程序后模块会再次广播；
- 签名错误/时间戳过期/重放：丢弃并记录 `last_error`（细节只进 debug trace）。

### 安全说明

HMAC key 是编译期常量，只用于「其它普通应用无法伪造广播」，不是服务端密钥；
真正确权仍依赖微信下发、2 小时过期的 JWT。
### 可靠推送：ContentProvider（推荐模块同时调用）

广播在 App 进程被系统回收时可能不投递（Android 14 cached-app deferral / 厂商后台限制），
模块应同时（或失败后）调用：

```java
Bundle b = new Bundle();
b.putString("payload", jsonPayload(code, token, ts));
b.putString("sig", hmac(canonical(code, token, ts)));
getContentResolver().call(Uri.parse("content://com.sh1roko.sdjupocket.elec"), "push", null, b);
```

Provider 会按需拉起 App 进程，返回 `Bundle{accepted=true}`；校验失败时 accepted=false（细节见 App debug trace）。
扁平 extras（`token/code/ts/sig`）同样支持。
