# SDJU 接口探测记录（口袋电机）

> 本文档由实际请求验证得出，凭据不入库。脚本见 `tools/recon/`。
> 记录时间：2026-10-21

## 0. 结论速览

| 功能 | 数据源 | 状态 |
|---|---|---|
| 统一登录 | authserver.sdju.edu.cn (lyuapServer CAS) | ✅ 已验证（含验证码处理） |
| 达达码 60s | mportal `/application/mobile/dada/getDadaQrcode` | ✅ 已验证（返回 qrcode 密文串） |
| 学生信息 | mportal `/application/mobile/getMobileCasUser` | ✅ 已验证 |
| 课表 | jwgl.sdju.edu.cn（EAMS uniapp） | CAS 换取 idToken 后读取课表 |
| 校园卡余额/消费 | i电机 `/openservice/miniprogram/*` 或 epay（aTrust 后） | ⏳ 待 token |
| 宿舍用电 | i电机 elecQuery（aTrust 后） / zhhq | ⏳ 待 token |

## 1. 统一认证 CAS（lyuapServer）

### 1.1 登录

```
POST https://authserver.sdju.edu.cn/lyuapServer/v1/tickets
Content-Type: application/x-www-form-urlencoded          # 必须是 form，JSON 会 500
Origin: https://authserver.sdju.edu.cn
Referer: https://authserver.sdju.edu.cn/lyuapServer/login
loginUserToken: <jsbn_rsa("lyasp" + 毫秒时间戳)>        # 反重放
loginToken: loginToken

username=学号&password=<jsbn_rsa(密码)>&service=<回调地址>&loginType=0&id=&code=&otpcode=
```

- 成功：`{"tgt":"TGT-...","ticket":"ST-..."}`（ticket 已绑定 service）
- 失败：`{"data":{"code":"PASSERROR","data":"<错误次数>"}}`
- 失败计数：`GET /lyuapServer/login/passError?loginAccount=<学号>` → `{"data":N}`；登录成功归零
- 失败次数达到阈值（约 3 次）后 **强制图形验证码**，错误格式返回 500「请求操作失败!」

### 1.2 图形验证码（仅失败次数达阈值时）

```
GET https://authserver.sdju.edu.cn/lyuapServer/kaptcha
→ {"kaptchaType":"1","uid":"<uid>","content":"data:image/png;base64,...","timeout":300}
```

- 内容为**算术题**图片（100x25），如 `3+8=`，需把计算结果作为 `code`，`id` 用返回的 `uid`。
- 登录请求带上 `id=<uid>&code=<结果>` 即可。
- 建议 App 内做「失败后弹验证码」的降级 UI；正常密码正确时不会触发。

### 1.3 非标 RSA（jsbn，无 PKCS#1 填充）

- 公钥硬编码在 `app.js`：`public_exponent=010001`，`modulus=00b5eeb1...1e7b1`（1024-bit）
- 加密算法（`rsa_jsbn.py` 已实现）：
  1. 文本按 UTF-16 码元取数组，**每 chunkSize = 2*h(m) = 126 个码元** 分块，末尾补 0 到整块；
  2. 每块内 16bit 小端拼成大整数：`val += (u[2r] | u[2r+1]<<8) << 16r`；
  3. `c = pow(val, e, n)`（**textbook RSA，无填充**）；
  4. 输出小写 hex（每 digit 4 位十六进制，定宽），多块用**空格**连接。
- 注意：不是 base64、不是 PKCS#1；用错格式服务端返回 PASSERROR 或 500。

## 2. 融合门户 mportal（电机一卡通后端）

服务：`https://mportal.sdju.edu.cn/application/mobile/casLogin`

1) CAS 登录时 service 用 `https://mportal.sdju.edu.cn/application/mobile/casLogin`；
2) `GET https://mportal.sdju.edu.cn/application/mobile/casLogin?ticket=ST-...` → 302 到 `/mobile/portal/?id=...`，设 `SESSION` cookie；
3) 之后所有 `/application/mobile/*` 接口带该 cookie 即可。

### 2.1 接口（全部 GBK 编码，需 `content.decode('gbk')`）

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/application/mobile/getMobileCasUser` | 学生信息（userName/loginName 等） |
| POST | `/application/mobile/dada/getDadaQrcode` | 达达码：`data.qrcode` 字符串 + `data.code` |
| POST | `/application/mobile/all/functionList` | 应用列表（含教务系统/我的课表/达达码/电机一卡通） |
| POST | `/application/mobile/schedule/list` | 课表（参数未知，当前 500） |
| POST | `/application/mobile/schedule/listCount` | 课表数量 |
| POST | `/application/mobile/getCardDataByInfo?id=0` | 门户卡片数据（需页面 id） |
| POST | `/application/mobile/getCardHeadInfo?id=0` | 卡头配置 |

达达码返回示例：
```json
{"msg":"操作成功","code":0,"data":{"code":"0","qrcode":"SWO5_rPDw6ipvZxMt4lqg0hRV6I4flUZG7DS/cG3mQEY2SrrIM1rSZae7cbtXdSvL9raAIGXUw0Vb3i0HgIVtCEMaF7IFlHBFwNVh/W7TbJM="}}
```

## 3. 教务 EAMS

- 域名 `https://jwgl.sdju.edu.cn`（**校外可直连**，非 aTrust），uniapp 入口 `/uniapp/index.html`（200）
- CAS service：
```
https://jwgl.sdju.edu.cn/eams-door/jwt/cas/login?redirect_uri=https://jwgl.sdju.edu.cn/uniapp/index.html
```
- 换取 JWT：
```
GET https://jwgl.sdju.edu.cn/eams-door/jwt/cas/login?ticket=ST-...&redirect_uri=https://jwgl.sdju.edu.cn/uniapp/index.html
→ 302 https://jwgl.sdju.edu.cn/uniapp/index.html?state=null&idToken=eyJhbGciOiJIUzI1NiJ9...
idToken payload: {"iss":"supwisdom","exp":...,"username":"<学号>"}
```
- 课表请求 `GET /eams-door/api/v1/protal-schedule/getSchedules?date=YYYY-MM`，带 `X-Id-Token`，兼容请求头见 `JwglClient`。

### 3.1 教务 Web 通道

考试、成绩和培养方案使用同域独立网页会话。先访问 `/login`，用 `https://jwgl.sdju.edu.cn/sso/login` 作为 CAS service 取得票据，在相同的内存 CookieJar 中完成回跳。教务读取限定为本站 HTTPS，重定向至登录页时刷新会话。所有业务读取使用 GET。

| 菜单或用途 | 路径 | 解析方式 |
| --- | --- | --- |
| 教务菜单 | `/home/menu` | 按标题查找同源学生端入口 |
| 考试信息 | `/for-std/exam-arrange` | 跟随至个人页，读取 `table.exam-table`，`.finished` 为已结束组，`.precautions-cell` 为须知 |
| 我的成绩 | `/for-std/grade/sheet` | 从个人页路径或内联变量取得学生内部编号，从学期选项取得学期编号 |
| 学期成绩 | `/for-std/grade/sheet/info/{studentId}?semester={semesterId}` | 读取 `semesterId2studentGrades` 对应学期，仅显示 `published` 为真的记录 |
| 重修标记 | `/for-std/grade/sheet/get-not-retake-grade/{studentId}` | 非空的 `notRetakeGradeIds` 中未包含的记录按教务页规则标记为重修 |
| 培养方案完成情况 | `/for-std/program-completion-preview` | 读取内联 `model` 中的 `requireInfo`、`completionSummary`、`moduleList` 及 `outerCourseList`。只保留课程和进度字段，不保留个人档案 |

内部编号由登录后的入口返回，不接受手工输入。只读展示不调用教务页面中的提交、申请、认定及浏览记录写入操作。

## 4. 一卡通 xncard（i电机）

- API base：`https://xncard.sdju.edu.cn/openservice`（公网可达）
- CAS 入口：`/openservice/sso/login` → 302 到 CAS，service=`https://xncard.sdju.edu.cn/openservice/sso/auth`
  - 用 ticket 回调 `/openservice/sso/auth?ticket=ST-...` → 设 `JSESSIONID`，302 到 `/openservice/`（404）
- 小程序鉴权：所有 `/miniprogram/*` 需要 header `sw-Authorization: <token>`（否则 403）
  - token 由 `POST /wechatauth/token {code:<wx.login code>}` 获取（微信 openid 绑定）
  - 绑定账号：`POST /wechatauth/bindaccount {custname, stuempno, paypwd, code, model}`，字段为自定义加密（见小程序 JS `encrypted()`）
- 已知接口（供后续补全）：`/miniprogram/offline`（达达码）、`accountinfo`、`getbilldata`、`queryelecresult`、`queryrooms`、`queryfloors`、`querybuilds`、`querydistricts`、`queryarea` 等

## 5. aTrust 零信任（校园卡门户 / 后勤 / 办事大厅）

- `card.sdju.edu.cn/epay`、`zhhq.sdju.edu.cn`、`ehall.sdju.edu.cn`、`xjwgl.sdju.edu.cn` 校外均 302 到 `https://atrust.sdju.edu.cn:443/controller/v1/public/verify?t=<JWT>`
- aTrust 认证配置：`GET https://atrust.sdju.edu.cn/passport/v1/public/authConfig` → 首认证为 CAS（`/passport/v1/public/casLogin?sfDomain=cas`）
- 详见 `docs/API-NOTES-atrust.md`

## 6. 对 App 的实现含义

1. **登录**：CAS 表单登录（jsbn RSA + 反重放头），保存 TGT/ticket；失败次数达阈值时再弹图形验证码（算术题）。
2. **达达码**：mportal 会话调用 → 60s 重新拉取；qrcode 字符串即二维码内容（待确认是否为最终展示形态）。
3. **课表**：jwgl uniapp idToken。
4. **校园卡/电费**：优先 i电机 token；若必须微信则改用 aTrust WebVPN 走 epay/zhhq。
5. 所有 mportal 响应按 **GBK** 解码；xncard 响应为 UTF-8 JSON。

---

## 7. 【补充】jwgl EAMS uniapp 接口（已验证）

API base：`https://jwgl.sdju.edu.cn/eams-door`

鉴权头（三选，实测都要）：
```
X-Id-Token: <idToken>
X-FORWARD-ID-TOKEN: <idToken>
Authorization: JWTToken  <idToken>          # 注意 JWTToken 后有两个空格
Accept: application/json
```

已验证接口：

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/api/v1/portal/home/user-info` | 学生信息：`data.user.nameZh`（姓名）、`data.account`（学号） |
| GET | `/api/v1/protal-schedule/getSchedules` | **课表**（注意拼写 protal）|
| GET | `/api/v1/protal-message/get-notifications` | 通知 |
| GET | `/api/v1/messageCenter/*` | 消息中心 |
| GET | `/api/v1/v1/personalData/getMyECard` | 待确认（404） |

传入 `date=YYYY-MM` 时，实测返回指定月及前后各三个月的数据。2026 年 11 月查询范围为 8 月至次年 2 月，2027 年 5 月查询范围为 2 月至 8 月。不同学期可能同时出现在一份响应中。

将每个日期退到当周周一，再减去 `weekIndex - 1` 周，得到对应学期的首周周一。按目标学期筛选，排除 `teachingWeek=false` 的假期。类型 0 的日历记录也参与统计周数。实测 2026–2027 学年第一学期始于 2026-09-14，共 18 周，第二学期始于 2027-02-22，共 21 周。不要把最后一节课的周次当成学期长度。

按日期分组的响应示例如下。
```json
{"2026-10-22":[{"type":1,"place":"临港校区 C教 C教114","context":"思想道德与法治","startTime":"08:10","endTime":"09:40",
 "startTimeApp":810,"endTimeApp":940,"scheduleDate":"2026-10-22","whatDay":"周四","weekIndex":6,
 "weekIndex2Dates":"26年10月19日-26年10月25日","teachingWeek":true}]}
```

字段含义：`context`=课程名，`place`=地点，`startTime/endTime`=节次时间，`weekIndex`=教学周，`weekIndex2Dates`=该周日期区间。

## 8. 最新数据源结论（替代计划书 R1）

| 功能 | 最终数据源 | 状态 |
|---|---|---|
| 登录 | CAS（authserver，jsbn RSA） | ✅ |
| 学生姓名 | jwgl user-info 或 mportal getMobileCasUser | ✅ |
| 达达码 | mportal `/application/mobile/dada/getDadaQrcode` | ✅ |
| 课表 | jwgl `/eams-door/api/v1/protal-schedule/getSchedules` | ✅（按学期代表月份查询，按首周周一分组） |
| 一卡通余额/流水 | i电机 token / aTrust epay | ⏳ |
| 宿舍用电 | i电机 token / aTrust zhhq | ⏳ |

