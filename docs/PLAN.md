# SDJUPocket 开发计划（v0.1 · 待审阅）

> 本文件是**计划框架**，不是实现承诺。环境探测已完成，小程序静态分析已启动，**代码尚未开工**。
> 生成时间：2026-10-21

---

## 0. 方案一句话

Kotlin + Jetpack Compose + Miuix 的单 Activity 应用。数据不自己造，全部来自学校现有后端：

- **统一认证** `https://authserver.sdju.edu.cn/authserver`（金智 CAS/LDAP）
- **一卡通（i电机 后端）** `https://xncard.sdju.edu.cn/openservice`（新中新）
- **融合门户（电机一卡通 后端）** `https://mportal.sdju.edu.cn`（金智融合门户）
- **教务（课表）** `https://xjwgl.sdju.edu.cn/jwglxt`（正方，校外需 aTrust 零信任，见风险 R1）

本地用 Room 分账号落库、去重、增量刷新；UI 按你的 4 Tab 规格实现。

---

## 1. 环境探测结果

### 1.1 主机与构建环境

| 项 | 结果 |
|---|---|
| OS | Windows 11（MSYS2 bash + PowerShell 7） |
| JDK | 默认 25.0.3；Android Studio 自带 JBR **21.0.10**（构建用它） |
| Android SDK | platforms/android-36.1、build-tools 36.1.0 / 37.0.0、platform-tools 37.0.0 |
| Gradle | 无全局 CLI；`~/.gradle/wrapper/dists` 已缓存 **gradle-9.6.1**、gradle-8.10.2，可直接用 wrapper |
| Android Studio | 已安装 |
| 依赖仓库 | `dl.google.com` ✅、`services.gradle.org` ✅、`maven.aliyun.com` ✅（central/google 镜像均通）、`repo1.maven.org` ❌ |
| GitHub | `github.com` 通但 DNS 抖动（偶发解析超时）；`api.github.com` ✅ |
| 结论 | **用 aliyun 镜像 + 官方 Google 仓库**；已实测 `top.yukonga.miuix.kmp:miuix-ui:0.9.4` 可拉取 |

### 1.2 调试设备

| 项 | 结果 |
|---|---|
| 机型 | MEIZU 20（meizu_20_CN），Flyme，**Android 16 / SDK 36**，arm64-v8a，1080×2400 @450dpi |
| 连接 | adb over Wi-Fi `192.0.2.10:5555`（当前是家用网络，**不在校园网**） |
| Root | ✅ **KernelSU**（`su` 可用，`u:r:ksu:s0`）→ 能读微信私有目录，也可装系统 CA 做抓包 |
| 微信 | com.tencent.mm **8.0.76** |
| 结论 | 可直接 `adb install` 联调；root 权限让"抓包补证"成为可行选项 |

### 1.3 目标小程序：已成功提取并解包

微信缓存目录 `/data/data/com.tencent.mm/MicroMsg/appbrand/pkg/general/` 内共 1248 个 wxapkg，按内容特征定位到目标：

| 小程序 | 缓存包 | 规模 | 结构 |
|---|---|---|---|
| **电机一卡通** | `_23297426_8.wxapkg`（564 KB） | 19 个文件 | 主色 `#932c31`；页面 index/index1/index2/logs/exit/webview |
| **i电机** | `_363092701_72.wxapkg`（3.1 MB） | 518 个文件 | appid `wxc32a5fd3f25dafaa`；含 `unicore_wasm_bg.wasm` |

关键结论（静态分析已确认）：

- **电机一卡通只是个"壳"**：`wx.login()` → 打开 webview
  `https://mportal.sdju.edu.cn/mobile/portal/preview1.html?code=<微信 code>`，
  三个入口为「达达码 / 考勤 / 电机一卡通」，数据全部由 **mportal 服务端渲染**。
- **i电机 是真正的一卡通 App**：API base `https://xncard.sdju.edu.cn/openservice`，已从 JS 提取到端点清单（待动态验证）：

```
/wechatauth/token            微信 code → token
/wechatauth/bindaccount      绑定学号/密码（含 bindaccountForSchoolmate / Byqy 变体）
/sso/login?code=             SSO code 换 token
/miniprogram/offline         达达码：返回 data.qrcode，前端 60s 定时重取（已确认 6e4 毫秒）
/miniprogram/accountinfo     账户信息 / 余额
/miniprogram/getbilldata     消费流水
/miniprogram/queryelecresult 用电查询
/miniprogram/queryroominfo | queryrooms | queryfloors | querybuilds | querydistricts | queryarea | queryelcsystem
/miniprogram/onlinecode      在线码（达达码/支付码候选）
/miniprogram/checkqrcode     扫码校验
```

### 1.4 校园系统可达性（当前校外网络实测）

| 域名 | 响应 | 含义 |
|---|---|---|
| authserver.sdju.edu.cn | 200 | 金智统一认证，**公网可达，可自动化登录** |
| mportal.sdju.edu.cn | 302 → authserver | 融合门户，公网可达（需 CAS 票） |
| xncard.sdju.edu.cn | 301 → /epay/ | 一卡通，公网可达 |
| xjwgl.sdju.edu.cn/jwglxt | 302 → atrust | 正方教务，**校外需 aTrust 零信任网关** |
| ehall.sdju.edu.cn | 302 → atrust | 办事大厅，校外需 aTrust |
| jwc.sdju.edu.cn / www.sdju.edu.cn | 200 | 教务处/主页 |

---

## 2. 功能 → 数据源映射（初步）

| 需求功能 | 首选数据源 | 置信度 | 备注 |
|---|---|---|---|
| 达达码（60s 刷新） | `POST /openservice/miniprogram/offline` → `data.qrcode` | 高（代码已见定时器） | 需确认是否绑定微信 openid |
| 校园卡余额 | `/miniprogram/accountinfo` | 高 | |
| 校园卡今日消费/流水 | `/miniprogram/getbilldata` | 中 | 需确认查询区间与分页 |
| 本周/月/年/累计消费 | 本地按流水聚合 | 中 | 依赖流水可回溯范围 |
| 常消费商户 | 本地按商户聚合流水 | 中 | 同上 |
| 宿舍用电余额/昨日用电 | `/miniprogram/queryelecresult`（+房间绑定查询） | 中 | 需确认返回字段 |
| 日/周/月用电柱状图 | 接口 + 本地累积表 | 中 | 若接口只给近 N 天，则自建累积 |
| 余额折线 7/30/90 天 | 本地余额快照表 | 中高 | 每次刷新写一条快照 |
| 课表 / 今日课程 / 校历节次 | **未定**（见 R1） | **低** | 两个小程序都没有课表功能 |
| 登录 | 统一认证 CAS | 高 | |

---

## 3. 关键未知与风险（Phase 1 必须逐个关闭）

| 编号 | 风险 | 影响 | 应对 |
|---|---|---|---|
| **R1** | **课表数据源不明**：两个小程序都没有课表；正方教务在校外被 aTrust 拦截 | 课表页 + 概览第一卡 | 候选 A：mportal 门户"我的课表"接口（只需 CAS）；B：aTrust 自动化（复杂）；C：校园网直连 jwglxt；D：手动导入课表(ICS/表格)。**需你拍板降级方案** |
| R2 | i电机 token 由微信 `wx.login` 换取，纯 Android App 无微信 code | 整个 i电机 数据链 | 验证 `/sso/login?code=` 能否吃 CAS 票；或 `/wechatauth/bindaccount` 是否接受学号+密码；再不行抓包复刻 code 流程 |
| R3 | 达达码是否与微信身份/设备绑定 | 达达码页 | Phase 1 抓包 + 重放验证 |
| R4 | 用电接口是否直接给日/周/月聚合 | 宿舍用电页 3 张图 | 缺啥自己累积（首次只显示可用区间） |
| R5 | 校园卡流水回溯深度有限 | 年/累计消费 | 本地累积 + 明确标注"自首次使用起" |
| R6 | 节次时间、教学周起始日来源 | 课表页/今日进度 | 教务接口优先，否则内置可编辑配置 |
| R7 | GitHub 推送 DNS 抖动 | 版本控制 | 本地 commit 为准，push 重试/走镜像 |
| R8 | 学校接口变更、账号风控 | 长期可用性 | 集中封装 + 失败降级 + 免责声明 |

---

## 4. 技术方案

### 4.1 技术栈

| 层 | 选型 |
|---|---|
| 语言/构建 | Kotlin 2.4.20、AGP 9.4.1、Gradle 9.6.1、JDK 21 |
| UI | Jetpack Compose（Compose Multiplatform 1.12.0）+ **Miuix 0.9.4**（`top.yukonga.miuix.kmp:miuix-ui`） |
| 架构 | 单 Activity + Navigation Compose；MVVM（ViewModel + StateFlow） |
| 网络 | OkHttp 5 + kotlinx.serialization + `CookieJar` |
| 存储 | Room（KSP）+ DataStore(Proto/Preferences) |
| 安全 | androidx.biometric + Android Keystore（EncryptedSharedPreferences 存凭据/PIN 哈希） |
| 图表 | Compose Canvas 自绘（柱状/折线/日历热力图），不引第三方图表库 |
| 二维码 | ZXing core（本地生成，不联网） |
| minSdk / target | 26（模糊效果 31+ 优雅降级）/ 36 |

> M0 先做**工具链 spike**：AGP 9 + Kotlin 2.4 + Miuix 0.9.4 能否编译、安装、渲染，失败则回退到 AGP 8.13 / Compose 1.9 组合（代码无需改动）。

### 4.2 工程结构（单 module 分包，降低构建风险）

```
app/src/main/java/com/sh1roko/sdjupocket/
  ui/theme/              Miuix 主题、配色方案（跟随系统/浅/深）
  ui/component/          通用卡片、图表、周选择器、课表格子
  ui/screen/overview/    概览
  ui/screen/dada/        达达码
  ui/screen/timetable/   课表
  ui/screen/more/        更多（生活服务/外观/账号入口）
  ui/screen/electricity/ 宿舍用电
  ui/screen/card/        校园卡
  ui/screen/login/       登录
  ui/screen/security/    安全
  ui/screen/about/       关于
  data/remote/cas/       统一认证（RSA/AES + execution）
  data/remote/xncard/    一卡通 API + 拦截器
  data/remote/portal/    mportal（如课表走门户）
  data/local/db/         Room：entity/dao/migrations
  data/local/prefs/      DataStore 设置项
  data/repo/             仓储 + 刷新编排
  domain/                模型、聚合、周次/时间换算
  tools/                 调试用 CLI/脚本（可选）
```

### 4.3 认证与会话

1. CAS：GET 登录页 → 解析 `execution`/`pwdEncryptSalt` → 密码 AES/RSA 加密 → POST 表单；
2. 拿 `service ticket` → 换 mportal 会话 Cookie / xncard token（`/sso/login?code=`）；
3. Cookie/token 加密落库；401/retcode 失效自动重登一次，失败弹登录；
4. 登录页同时提供"退出登录"。

### 4.4 本地数据库（分账号 + 去重）

| 表 | 唯一键 | 说明 |
|---|---|---|
| account | id | 学号、姓名、头像（可选） |
| session | account_id | cookie/token 密文、过期时间 |
| semester / course / course_time | (account_id, 学期, 课程码, 周次位图) | 课表 |
| elec_reading | (account_id, room, date) | 每日用电/余额快照 |
| balance_snapshot | (account_id, date) | 余额折线 |
| card_tx | (account_id, tx_id) | 消费流水，`@Upsert` 去重 |
| merchant_stat | (account_id, merchant) | 商户聚合缓存 |
| settings / security | account_id 或全局 | 外观、PIN 哈希、生物识别开关 |

刷新时统一 `upsert`（唯一键 + IGNORE），重复拉取不产生重复行。

### 4.5 UI 实现要点（对齐你的规格）

- **概览**：3 张卡（今日课程+实时进度条 / 剩余电量+"按7天用量还能用x天" / 今日消费+余额），卡片可点跳转；右上角刷新。
- **达达码**：60s 倒计时环 + 自动/手动刷新；二维码尺寸自适应；可选屏幕常亮。
- **课表**：顶部周选择（第 N 周 + 日期区间），`HorizontalPager` 左右滑周；7 列 × 节次网格，左侧列显示节次+时间；格内格式 `课程名-教室`；右上角刷新。
- **宿舍用电**：双卡片（剩余电量 / 昨日用电+折合金额）→ 柱状图（日/周/月切换，按屏宽自适应柱数）→ 月历热力 → 余额折线（7/30/90 切换）→ 右上角刷新。
- **校园卡**：余额卡（"更新于 xx"）→ 本周/本月/本年/累计 → 常消费商户横向条形图 → 右上角刷新。
- **更多**：生活服务（宿舍用电、校园卡）/ 外观（配色方案三选、模糊顶底栏、类 Apple 悬浮底栏、液态玻璃、预测性返回）/ 账号（登录项显示未登录或姓名、安全、关于）。
- **外观技术**：模糊用 RenderEffect(API31+) 降级为半透明；悬浮底栏用 Miuix 组件 + 液态玻璃效果；预测性返回开 `enableOnBackInvokedCallback` 并接 `OnBackInvokedCallback`。
- **安全**：4 位 PIN（PBKDF2 哈希存储，可改可关），生物识别（BiometricPrompt），冷启动/回前台加锁。
- **关于**：仓库地址、作者、MIT 许可、数据来源声明与免责声明。

---

## 5. 里程碑与提交节奏

| 阶段 | 内容 | 验收 |
|---|---|---|
| M0 | 骨架工程 + 工具链 spike | 能编译、装上手机、Miuix 组件可见 |
| M1 | CAS 登录链路（先写 Python/Kotlin 探针验证，再落 App） | 用测试账号登录成功，拿到 mportal cookie |
| M2 | i电机 token 与一卡通 API（余额/流水/达达码） | 探针能出真实数据 |
| M3 | **课表数据源攻坚（决策点）** | 确定方案并拿到一周课表 |
| M4 | 导航骨架 + 四 Tab 空页 | 真机截图 |
| M5 | 功能页逐页落地（概览→达达码→课表→用电→校园卡） | 每页截图 |
| M6 | 更多/外观/安全/关于 + 登录页 | 逐项回归 |
| M7 | 真机验收、性能、README、Release 签名 | 完整走查 |

**每完成一个小改动就 `git commit`**（中文 conventional commit），阶段末 push。

---

## 6. 测试与验收

- 测试账号 `0000000000` 只写入 `local.properties`（已 gitignore）与本地数据库，**绝不入库**。
- 单元测试：CAS 加密、周次换算、Upsert 去重、聚合统计、时间进度。
- 真机：四 Tab 走查 + 截图；杀进程重启保持登录；PIN/生物识别回归；弱网/失败降级。
- 验收按你的需求条目逐条打勾（会单独出一份 checklist）。

---

## 7. 需要你拍板（7 个问题）

1. **课表降级**：若必须 aTrust/校园网才能拿课表，你接受哪种？（A 只在内网可用 B 我来实现 aTrust 自动登录 C 课表手动导入）
2. **登录方式**：App 内直接填统一认证账号密码（保存本地）是否 OK？（这是最可行路径）
3. **应用名/包名**：建议 `SDJUPocket` / `com.sh1roko.sdjupocket`，可否？
4. **主题色**：跟 Miuix 默认蓝，还是复刻小程序红 `#932c31`？
5. **多账号**：需求提到"分账号保存"，是否需要在"登录项"里支持多账号切换？
6. **达达码页**：是否加"屏幕常亮/自动提亮"？
7. **开发方式**：实现阶段是否允许我开子代理并行（API 探测 / UI / 测试分工）？

---

## 附：本轮已完成 / 未做的事

**已完成**：主机与设备探测、网络与依赖源验证、微信小程序包定位与解包、两个小程序的 API 端点静态提取、校园系统可达性实测。

**未做（等你确认后开工）**：任何登录/API 调用（未使用测试账号）、未写任何业务代码、未安装任何东西到手机、未向仓库提交除本计划外的内容。
