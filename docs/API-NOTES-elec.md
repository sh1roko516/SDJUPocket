# 宿舍电费接口（i电机 电控缴费）— ProxyPin 抓包实证

> 2026-10-22 通过 ProxyPin（Android，SSL 拦截）抓取 i电机 小程序真实请求。
> 账号：0000000000；房间号：122214（22 号公寓 214）。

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

字段：`jlsj`=抄表时间，`zdl`=总电量读数，`yydl`=已用电量读数，`yestdayusage`=**当日用电量（度）**，`ssdm`=楼栋#房间（如 `22#214`）。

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
