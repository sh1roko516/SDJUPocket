# 口袋电机 · 构建说明（M0）

> 这是从 M0 开始累计的历史构建与验证记录。当前版本矩阵、工程入口和回归命令见[开发手册](DEVELOPMENT.md)。
>
> 真机验证环境：MEIZU 20（Android 16，1080x2400，adb 192.0.2.10:5555），Windows 11 + MSYS bash。
> 截图见 docs/screenshots。

## 1. 最终版本矩阵

| 组件 | 版本 | 说明 |
| --- | --- | --- |
| Gradle | **9.6.1** | 使用本机缓存发行版（`~/.gradle/wrapper/dists/gradle-9.6.1-bin/…`），wrapper 已提交 |
| AGP | **9.4.1** | `com.android.application` |
| Kotlin | **2.4.20** | KGP + `org.jetbrains.kotlin.plugin.compose`（Compose 编译器随 Kotlin 版本） |
| Compose Multiplatform | **1.12.0** | 由 Miuix 传递引入；Android 侧实际解析为 `androidx.compose.*:1.12.0` |
| Miuix | **0.9.4** | `top.yukonga.miuix.kmp:miuix-ui:0.9.4`（android 变体 `miuix-ui-android`） |
| JDK | **21** | `C:/Program Files/Android/Android Studio/jbr`（系统默认 JDK 25 不可用） |
| minSdk / targetSdk / compileSdk | **26 / 36 / 37** | compileSdk 必须是 37，见坑 3 |
| Build Tools | 36.1.0 / 37.0.0 | 已安装，AGP 自动选择 |
| Activity Compose | 1.13.0 | |
| core-ktx / lifecycle | 1.19.1 / 2.11.0 | |

**应用信息**：包名 `com.sh1roko.sdjupocket`，应用名「口袋电机」，入口 `com.sh1roko.sdjupocket/.MainActivity`，
debug 版本也**不加** `applicationIdSuffix`，保持包名干净（见 `app/build.gradle.kts`）。

## 2. 构建命令（可直接复制）

MSYS bash / Git Bash：

```bash
export JAVA_HOME="C:/Program Files/Android/Android Studio/jbr"
export PATH="$JAVA_HOME/bin:$PATH"
cd /i/SDJUPocket/SDJUPocket

./gradlew :app:assembleDebug          # 产出 app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:assembleRelease        # 可选：R8 + 资源压缩
./gradlew clean :app:assembleDebug    # 全量重建
```

Windows CMD / PowerShell：

```bat
set "JAVA_HOME=C:\Program Files\Android\Android Studio\jbr"
cd /d I:\SDJUPocket\SDJUPocket
gradlew.bat :app:assembleDebug
```

> 注意：`gradle.properties` 里已写 `org.gradle.java.home=C:/Program Files/Android/Android Studio/jbr`，
> 因此**不设 JAVA_HOME 也能构建**；显式设置只是为了让 `gradlew` 启动器本身也用 21。

## 3. 安装 / 启动 / 截图

```bash
cd /i/SDJUPocket/SDJUPocket

adb connect 192.0.2.10:5555                       # 无线调试设备，已连接可跳过
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n com.sh1roko.sdjupocket/.MainActivity

adb exec-out screencap -p > docs/screenshots/01-main.png
adb shell input tap 675 2300                          # 第 3 个 tab「课表」(1080x2400)
adb exec-out screencap -p > docs/screenshots/02-tab-schedule.png

adb shell pidof com.sh1roko.sdjupocket                # 非空 = 进程活着
adb logcat -d -t 300 | grep -E "FATAL EXCEPTION|AndroidRuntime"   # 崩溃排查
```

底部 tab 的点击坐标（横屏 1080 宽，4 等分）：概览 x=135、达达码 x=405、课表 x=675、更多 x=945，y≈2300。

## 4. 坑与绕过（按踩坑顺序）

1. **AGP 9 内置 Kotlin 版本太旧**：AGP 9.4.1 内置的是 KGP **2.2.10**，无法读取 Miuix 0.9.4 的 Kotlin **2.4.20** 元数据。
   → 在 `gradle.properties` 写 `android.builtInKotlin=false`，并正常应用 `org.jetbrains.kotlin.android` 2.4.20。
   （报错原文：*The 'org.jetbrains.kotlin.android' plugin is no longer required for Kotlin support since AGP 9.0.*）

2. **AGP 9 新 DSL 与 KGP 2.4.20 不兼容**：只关内置 Kotlin 还不够，会报
   *The 'org.jetbrains.kotlin.android' plugin is not compatible with AGP's 9.0 new DSL (`android.newDsl=true`)*。
   → 追加 `android.newDsl=false`（AGP 10 之前有效，届时需迁移到内置 Kotlin）。

3. **Miuix 0.9.x 强制 compileSdk 37**：`miuix-ui-android` 的 `META-INF/.../aar-metadata.properties` 中
   `minCompileSdk=37`（因为它依赖 androidx.compose 1.12.0，后者同样要求 37）。**降级 miuix 0.9.3/0.9.2/0.9.1/0.9.0 依然是 37**，
   所以唯一路径是升 compileSdk：
   ```bash
   "$JAVA_HOME/bin/java" -version   # 确认 21
   "<SDK>/cmdline-tools/latest/bin/sdkmanager.bat" --install "platforms;android-37.0"
   ```
   然后 `app/build.gradle.kts` 里 `compileSdk = 37`。**targetSdk 仍为 36**（运行行为按 36）。
   若后续必须 compileSdk=36，只能放弃 Miuix 或等其下调 minCompileSdk。

4. **不要混用 compose-bom / 手写的 compose 版本**：Miuix 的 Compose Multiplatform 依赖会解析成
   `androidx.compose.*:1.12.0`。一开始写了 `ui-tooling:1.12.0` 而 miuix 当时解析 1.11.1 会错位；
   现在统一交给传递依赖，**不显式声明 compose 版本**。要加 compose 组件（material3 等）请直接引对应 artifacts 并跟随 1.12.0。

5. **Maven 源**：`repo1.maven.org` 在本机不可用；`dl.google.com` 可达但偶发超时。
   `settings.gradle.kts` 的 `pluginManagement.repositories` 与 `dependencyResolutionManagement.repositories`
   都优先 `https://maven.aliyun.com/repository/google` → `/public`，再 `google()`/`mavenCentral()`（兜底）。

6. **services.gradle.org 不可达**：`gradle wrapper` 默认会校验发行版 URL 并失败（*Test of distribution url … failed*）。
   → 生成时加 `--no-validate-url`：`gradle wrapper --gradle-version 9.6.1 --distribution-type bin --no-validate-url`。
   另外 Gradle 9 要求目录里先有 `settings.gradle(.kts)` 才能执行 task，可在临时目录生成后把
   `gradle/wrapper/*`、`gradlew`、`gradlew.bat` 拷进仓库。**wrapper 已提交**，本机 9.6.1 已缓存，`./gradlew` 不会联网下载。

7. **默认 JDK 25**：直接用系统 JDK 会导致 AGP/Kotlin 工具链报错。统一用 Android Studio 的 JBR 21
   （`gradle.properties` 的 `org.gradle.java.home`）。

8. **Miuix API 速查**（0.9.4，源码从 sources jar / GitHub 确认）：
   - 主题：`top.yukonga.miuix.kmp.theme.MiuixTheme(colors = lightColorScheme())`，默认 primary 就是 `#3482FF` 蓝色系
   - `Scaffold(topBar, bottomBar, content: (PaddingValues)->Unit)`
   - `SmallTopAppBar(title = ...)`（固定标题栏）/ `TopAppBar(title, scrollBehavior)`（可折叠，需要 ScrollBehavior）
   - `NavigationBar { NavigationBarItem(selected, onClick, icon: ImageVector, label) }`
   - 文本用 `top.yukonga.miuix.kmp.basic.Text`，样式 `MiuixTheme.textStyles.{title1/2…}`，颜色 `MiuixTheme.colorScheme.*`
   - Miuix 自带图标只有 Search/Close/Check/Sidebar 等少数几个；本项目 tab 图标用 `ImageVector.Builder` 手绘
     （见 `ui/theme/TabIcons.kt`，注意 `PathBuilder` 的包是 `androidx.compose.ui.graphics.vector`）。

## 5. 工程结构

```
SDJUPocket/
├── settings.gradle.kts            # 仓库镜像 + include(":app")
├── build.gradle.kts               # 插件版本统一声明（apply false）
├── gradle.properties              # JDK21 / builtInKotlin=false / newDsl=false
├── gradle/libs.versions.toml      # 版本目录（改版本优先改这里）
├── gradle/wrapper/                # Gradle 9.6.1 wrapper（含 jar）
├── gradlew, gradlew.bat
└── app/
    ├── build.gradle.kts           # compileSdk 37 / targetSdk 36 / minSdk 26
    ├── proguard-rules.pro
    └── src/main/
        ├── AndroidManifest.xml
        ├── res/values/{strings,themes}.xml
        └── java/com/sh1roko/sdjupocket/
            ├── MainActivity.kt            # enableEdgeToEdge + MiuixTheme + MainScreen
            ├── ui/theme/Theme.kt          # SdjupocketTheme 包装 MiuixTheme
            ├── ui/theme/TabIcons.kt       # 4 个手绘 tab 图标
            ├── ui/screen/MainScreen.kt    # Scaffold + 顶部标题 + 底部 4 tab（状态切页）
            ├── ui/screen/{Overview,DadaCode,Schedule,More}Screen.kt  # 4 个占位页
            ├── ui/screen/PlaceholderPage.kt
            ├── data/  domain/  di/        # 预埋分层，等待后续填充
```

## 6. 给后续 UI 开发的约定

- 新页面放在 `ui/screen/`，用 `MiuixTheme.colorScheme` / `MiuixTheme.textStyles` 取色取字，不要硬编码颜色。
- 换页：现在 `MainScreen` 用 `rememberSaveable { mutableIntStateOf(0) }` 切 tab；
  接 Navigation 时替换 `when(selectedTab)` 段即可，`MainTabs` 列表可直接复用。
- 加依赖优先走 `gradle/libs.versions.toml` 的 version catalog。
- 真机启动命令固定：`adb shell am start -n com.sh1roko.sdjupocket/.MainActivity`。

## 7. 已验证状态（M0）

- [x] `./gradlew :app:assembleDebug` 成功（Gradle 9.6.1 / AGP 9.4.1 / Kotlin 2.4.20）
- [x] 安装到 MEIZU 20（Android 16）成功，冷启动 1.2s，进程存活、无 FATAL
- [x] Miuix 主题 + 顶部标题「口袋电机」+ 底部 4 tab 正常渲染
- [x] tab 点击切换正常（概览 / 达达码 / 课表 / 更多）
- [x] 截图：01-main.png、02-tab-schedule.png、
      03-tab-more.png、04-tab-dada.png

## 8. M1 追加：真实登录 + 达达码

新增依赖（version catalog）：OkHttp 4.12.0、ZXing core 3.5.4、lifecycle-viewmodel-compose 2.11.0、JUnit 4.13.2（单测）。

分层（严格 MVVM，Composable 不发请求）：

```
app/src/main/java/com/sh1roko/sdjupocket/
├── PocketMotorApp.kt                 # Application，初始化 ServiceLocator
├── data/
│   ├── model/Models.kt               # CasTicket / MportalUser / DadaCode / 异常
│   ├── remote/Http.kt                # OkHttpClient + UA
│   ├── remote/cas/JsbnRsa.kt         # 非标 jsbn RSA（textbook RSA，16bit 小端分块）
│   ├── remote/cas/CasClient.kt       # CAS 表单登录（反重放头 loginUserToken）
│   ├── remote/mportal/PersistentCookieJar.kt  # SESSION cookie 持久化
│   ├── remote/mportal/MportalClient.kt        # ticket 换会话 / getMobileCasUser / getDadaQrcode
│   ├── local/SessionStore.kt         # SharedPreferences 会话
│   └── repository/{AuthRepository,DadaRepository}.kt
├── di/ServiceLocator.kt              # 手动 DI（无 Hilt）
├── ui/viewmodel/{Login,Dada,Overview}ViewModel.kt   # StateFlow
└── ui/screen/{LoginScreen,DadaCodeScreen,OverviewScreen,MoreScreen,MainScreen}.kt
```

单测：`app/src/test/.../JsbnRsaTest.kt`（5 个用例，含 Python 参考实现算出的明文→密文向量；`./gradlew :app:testDebugUnitTest` 全绿）。

实测注意（与 API-NOTES 有出入）：
- mportal 响应实测是 **UTF-8**（`Content-Type: application/json`），不是 GBK；代码先按 Content-Type charset → UTF-8 → GBK 兜底。
- `dada/getDadaQrcode` 用 **空表单 POST** 即可（`FormBody` 空体）。
- 登录失败返回 `{"data":{"code":"PASSERROR"|"NOUSER",...}}`，UI 直接展示错误码文案。
- Miuix `TextField` 使用 `TextFieldValue` 时必须保留 `selection`，否则光标每次回到 0，字符会**逆序**插入（已修）。

构建/安装命令同上；新增截图 05-dada.png、06-login.png。

### M1 未完成 / TODO

- 图形验证码（失败 3 次后）未做 UI，仅提示稍后重试。
- 密码未持久化（安全考虑），服务端会话过期后需重新登录；计划用 Keystore 加密保存。
- 多账号（accountId）仅预留 key，未实现切换。
- 课表 / 宿舍电量 / 校园卡仅占位卡片（接口待接）。

## 9. M2 追加：课表页 + 概览今日课表

### 数据链路（jwgl EAMS）

1. CAS 登录，service 换成
   `https://jwgl.sdju.edu.cn/eams-door/jwt/cas/login?redirect_uri=https://jwgl.sdju.edu.cn/uniapp/index.html`
2. `GET <service>&ticket=<ST>` **不跟随 302**（ServiceLocator 里用 `httpClient.newBuilder().followRedirects(false)`），
   从 `Location` 正则取 `idToken=<JWT>`；JWT payload 的 `exp` 即过期时间（≈8.3h）。
3. API：`GET https://jwgl.sdju.edu.cn/eams-door/api/v1/protal-schedule/getSchedules?date=yyyy-MM`
   头：`X-Id-Token` / `X-FORWARD-ID-TOKEN` / `Authorization: "JWTToken  " + token`（**两个空格**）/ `Accept: application/json`。
4. 响应是 **顶层 map**：`{"yyyy-MM-dd": [item, ...]}`（一次返回整学期，date 传当前月份即可；实测 2026-07-01..2027-01-31 共 215 天）。
   item 里 `type=1` 才是课：`context` 课程名、`place` 地点、`startTime/endTime`(HH:mm)、`weekIndex` 教学周；`type=0` 是日期占位（context/startTime 为 null），解析时过滤。
5. 教学周：第 1 周周一 = **2026-09-14**，18 教学周；每日 5 时段见 `ScheduleEntry.TIME_SLOTS`。
   节次由 startTime 匹配，跨节次用 endTime 推算 span（渲染时占多行）。

### 新增代码

```
data/model/ScheduleModels.kt        # ScheduleEntry + Semester（周次换算）
data/remote/jwgl/JwglClient.kt      # CAS -> idToken、getSchedules
data/remote/jwgl/ScheduleParser.kt  # map -> List<ScheduleEntry>
data/local/JwglCacheStore.kt        # idToken(exp) + 课表原始 JSON（按账号，6h）
data/repository/ScheduleRepository.kt  # 内存/本地/网络三级缓存
ui/viewmodel/ScheduleViewModel.kt   # 一次拉全学期，按 weekIndex 分组
ui/screen/ScheduleScreen.kt         # 周选择 + HorizontalPager + 7 列网格
ui/viewmodel/OverviewViewModel.kt   # 今日课表：上课中进度 / 下一节倒计时（30s tick）
ui/screen/OverviewScreen.kt         # 今日课表卡片可点击跳课表
```

设计取舍：
- idToken 在**登录时预热**（`AuthRepository.login` 里 best-effort 调 `warmUpToken`）；因为密码不落盘，过期后无法静默续期，
  课表页会显示「教务登录已过期，请退出后重新登录」。后续可用 Keystore 存密码做静默重登。
- 课表一次拉整学期，翻周只是切页不发请求；缓存 6h，刷新按钮强制绕过缓存。
- 网格高度用 `BoxWithConstraints` 自适应（5 节尽量撑满可视区，56~110dp/节）。
- 点周标题回到本周。

### M2 验证

- [x] 登录后自动预热 jwgl idToken，课表页显示第 6 周（10/19-10/25）真实课程
- [x] 左滑/HorizontalPager 切到第 7 周（10/26-11/1）
- [x] 概览今日课表卡片：「今天的课已结束 / 共 2 节课」+ 课程列表，点击跳课表页
- [x] 截图：07-schedule-week.png、08-schedule-next-week.png、09-overview-today.png

### M2 未完成 / TODO

- 跨节次课程已支持 span 占多行，但当前数据都是单节，未实测多节场景。
- 课表无「当前节次高亮」；接口没给教师名/空教室信息。
- 非教学周（假期）没有单独标记。
- idToken 过期需重新登录（密码未持久化）。

## 10. M4 追加：宿舍用电页 + 校园卡页 + 本地库

### 本地库选型（重要）

**用手写 SQLite（`SQLiteOpenHelper`），没有用 Room+KSP**：
AGP 9.4.1 + Kotlin 2.4.20 + `android.newDsl=false` 组合下，KSP 需要严格匹配 Kotlin 版本（且 AGP 9 内置 Kotlin 已关闭），
构建风险大；手写 SQLite 零新依赖、可离线验证。表结构和唯一键按需求实现，后续换 Room 只需替换 DAO 层。

表（`sdjupocket.db` v1，按账号隔离）：

| 表 | 字段 | 唯一键 | 写入策略 |
|---|---|---|---|
| account | id, studentNo, name | studentNo | upsert |
| elec_reading | accountId, roomId, date, usage, balance | (accountId, roomId, date) | 冲突 REPLACE（同日修正覆盖） |
| card_tx | accountId, txId, time, merchant, amount, type | (accountId, txId) | 冲突 IGNORE（流水不可变） |
| balance_snapshot | accountId, date, balance | (accountId, date) | 冲突 REPLACE |

课表缓存仍沿用原来的 SharedPreferences（未改动课表逻辑）。

### 数据源占位

真实数据在 i电机 `https://xncard.sdju.edu.cn/openservice/miniprogram/...`，需要 `sw-Authorization` token，
而 token 只能由微信 `wx.login` code 换（`/wechatauth/token`），纯 Android 拿不到；epay/zhhq 在 aTrust 后面且要二次认证。
因此本轮只做 UI + 模型 + 聚合 + 本地库：

```
data/remote/energy/ElectricityDataSource.kt   # interface + Unavailable 实现（返回 null）
data/remote/card/CardDataSource.kt            # 同上
data/repository/ElectricityRepository.kt      # 数据源 -> 本地库 -> 聚合
data/repository/CardRepository.kt
data/local/db/AppDatabase.kt                  # SQLiteOpenHelper + DAO
data/local/db/SampleDataSeeder.kt             # debug 示例数据（验证图表用）
```

接入时实现这两个接口即可，页面无需改动。

### 聚合口径

- 剩余电量 = 最新抄表 balance；「还能用几天」= balance / 近 7 天平均日用量
- 昨日用电 / 电费 = 昨日 usage × **0.6 元/度**（常量 `ElectricityRepository.DEFAULT_PRICE_PER_KWH`，TODO 接设置页）
- 日/周/月柱状图：本地先算好（日=近14天、周=近8周汇总、月=近6月汇总），UI 只切档位
- 热力图：当月每天用电量，颜色深浅按当月最大值归一
- 余额折线：近 90 天 `balance_snapshot`，UI 按 7/30/90 过滤
- 校园卡：本周/本月/本年/累计 = 按 `time` 前缀过滤的消费合计（排除「充值」）；常消费商户 = 商户金额 Top5

### 图表组件（纯 Compose Canvas，无第三方库）

`ui/component/charts/`：`BarChart`（柱状，自适应柱数/隔点标签）、`LineChart`（折线+渐变填充）、
`CalendarHeatmap`（月历热力图）、`HBarChart`（横向条形）。文字用 `nativeCanvas.drawText` + `Paint`（避免额外依赖）。

### 入口

- 概览页「宿舍电量 / 校园卡」卡片点击进入（MainScreen 内 `route` 状态 + `BackHandler` 返回）
- 「更多」页：`MoreScreen` 已预留 `onOpenElectricity` / `onOpenCard` 回调，由 MainScreen 传入（未改 MoreScreen 本身）

空数据状态：页面显示「数据接入中」卡片，不崩溃；debug 包额外显示「填入示例数据（调试）」按钮
（`BuildConfig.DEBUG` 守卫），用于验证图表渲染与聚合逻辑。

### M4 验证

- [x] 编译通过（AGP 9.4.1 / Gradle 9.6.1 / Kotlin 2.4.20）
- [x] 空态页面正常（数据源占位返回 null，不崩溃）：12-electricity-empty.png
- [x] debug 示例数据下图表正常渲染：13-electricity-sample.png（两卡+柱状图）、
      14-electricity-heatmap.png（日历热力图+余额折线）
- [x] 校园卡页聚合+商户条形图：15-card-sample.png
- [x] 返回键/顶部返回、刷新按钮正常；无 FATAL

调试入口（仅 debug 包）：空态页有「填入示例数据（调试）」按钮；注数据后页面底部无调试入口，
需要回空态可用 `adb shell run-as com.sh1roko.sdjupocket rm -f databases/sdjupocket.db`（先 force-stop）。

### M4 已知问题

- 热力图高度曾固定 190dp 导致内容压到图例文字，已改为 `BoxWithConstraints` 按列宽/行数自适应。
- 柱状图 x 轴密集时隔点显示标签（14 点时每 2 个）；10/20 与 10/21 标签相邻略挤。
- 校园卡示例数据下「本年=累计」（示例流水都在同一年），真实数据接入后自然区分。

### M4 未完成 / TODO

- 数据源未接入（等 i电机 token / aTrust 方案），当前仅本地缓存 + debug 示例数据
- 电价固定 0.6 元/度，未接设置页
- 「充值」记录没有单独展示；累计口径包含全部历史（数据源接入后回补）
- 图表未做点击交互（点柱子看当日明细）

## 11. M5：真实校园卡/电费接入（aTrust + epay）

### 链路（移植自 tools/recon/atrust）

1. **ATrust 登录**（无二次认证）：
   `authConfig` 拿 `csrfToken` → CAS 登录（service=`https://atrust.sdju.edu.cn:443/passport/v1/auth/cas?sfDomain=cas`，**带 :443**）
   → GET 回调（**不跟随 302**，从 Location 的 `data` 参数解出 `data.ticket`）→ POST `/controller/v1/public/reportEnv`
   → GET `/passport/v1/auth/authCheck`，`nextService` 为空即完成。
   所有 passport/controller 请求都带 `clientType=SDPBrowserClient&platform=Windows&lang=zh-CN` 和
   `x-csrf-token` / `x-sdp-traceid`(8hex) / `x-sdp-rid`(Base64 host)。
2. **epay 登录**：GET `card.sdju.edu.cn/` 过 WebVPN（下发 `sdp_app_session-443`）
   → CAS 登录（service=`https://card.sdju.edu.cn/epay/j_spring_cas_security_check`，**不能带 :443**，否则 NOREGISTER）
   → GET 该 service + ticket。
3. **数据**：`/epay/index/persontop.jsp`（余额，正则 `余额[：:]\s*([\d.]+)\s*元`）、
   `/epay/consume/query?pageNo=N&tabNo=1`（流水 HTML 表格）、
   POST `/epay/electric_simple/queryelectricbill`（`sysid=1&roomNo=xxx`，返回 JSON）。

### 踩过的坑（M5 关键）

1. **CAS 回调 URL 不能二次拼 `?`**：`...cas?sfDomain=cas` 再 `+ "?ticket="` 会变成两个问号 → 400。
   用 `HttpUrl.newBuilder().addQueryParameter` 追加。
2. **Cookie 持久化必须显式存 domain**：OkHttp `Cookie.toString()` 对 host-only cookie **省略 domain**，
   只存它会把 `sid`(atrust 域) 和 `sdp_app_session-443`(card 域) 还原到同一个 host，重启后 aTrust 会话丢失。
   现在快照格式是 `domain<TAB>cookie`，读取时用 `https://<domain>/` 解析。
3. **CookieJar 按 cookie.domain 分桶**，发送时用 `Cookie.matches(url)` 匹配：
   aTrust verify 是在 atrust 域响应里下发 **card 域**的 cookie，按请求 host 存会永远发不回 card。
4. **UA 必须是桌面 Chrome**：aTrust 对移动/非浏览器 UA 返回 **200 + JS 挑战页**
   （`locationUrl = .../verify?t=JWT`），不是 302。全局 UA 已改为
   `Mozilla/5.0 (Windows NT 10.0; Win64; x64) ... Chrome/126.0.0.0 Safari/537.36`。
5. epay 若仍返回上述 JS 拦截页，客户端会解析 `locationUrl` 手动 GET verify 后重试（最多 2 次）。
6. **Kotlin 源码里写正则要用原始字符串/正确转义**：生成代码时 `\s`/`\d` 丢反斜杠会导致
   `s`→`s`，余额/流水正则全部失效（表现就是「未找到校园卡余额字段」）。
7. 电费只返回「剩余电量」，没有历史；日用量用相邻两天余额差反推（`usage = -1` 标记未知）。

### 实现位置

```
data/remote/atrust/ATrustClient.kt      # CAS->reportEnv->authCheck，返回 sid cookie
data/remote/epay/EpayClient.kt          # epay CAS + persontop/consume/queryelectricbill（含 JS 拦截页跟随）
data/remote/epay/EpayHtmlParser.kt      # 余额/流水/电费 JSON 解析（与 Python 参考实现同正则）
data/remote/epay/EpaySession.kt         # 登录时预热 aTrust+epay（best-effort，不阻塞登录）
data/remote/epay/EpayCardDataSource.kt / EpayElectricityDataSource.kt   # 真实数据源
data/local/EpaySessionStore.kt          # logged_in + 房间号（设置项）
```

房间号：宿舍用电页顶部输入框 + 「保存并查询」，空时提示先填写。
debug 示例数据入口：连点「数据接入中」卡片 5 次才显示（`BuildConfig.DEBUG` 守卫），避免误触污染真实数据。

### M5 最终状态（真机已验证）

- [x] aTrust 登录链路（`warmUp: aTrust ok` / `warmUp: epay ok`），cookie 实测：
      atrust 域 `sid/sid.sig/straceid/...`、card 域 `sdp_app_session-443 / sdp_app_session-legacy-443 / JSESSIONID`，与 Python 完全一致
- [x] **校园卡真实余额/流水**：¥18.20 + 20 条真实流水写入 `card_tx`（txId=交易号，商户「一食堂一楼-6～15号」等）
- [x] 概览三卡真实数据（课表 / 宿舍电量 / 校园卡）
- [ ] 宿舍电费：epay `queryelectricbill`（sysid=1）对合法房间号（122214/236428）返回 `retcode=0` 但**无 restElecDegree**；
      未知格式返回 99。用户反馈电量可能在「电机一卡通」小程序内且需绑定房间号 → 数据源待确认（见 task-9）

### 最后 3 个关键坑（校园卡打通的决定性修复）

1. **重定向中途 Set-Cookie 必须用 network interceptor**：application interceptor 只包住整条 call，
   拿不到 verify 302 那一跳下发的 `sdp_app_session-443` → 必须 `addNetworkInterceptor`。
2. **aTrust 会 301 到明文 `http://card.sdju.edu.cn/`** 再 302 回 https，App 默认禁明文会抛
   `UnknownServiceException`。解法：`res/xml/network_security_config.xml` **仅对 card 域放开 cleartext**。
   注意 network interceptor 内不能改 host/port（OkHttp 抛 "must retain the same host and port"）。
3. **epay 登录成功判定**：不能只看 200，必须校验「最终 URL 在 card 域且正文不是 aTrust 挑战页」，否则 200 挑战页会误判成功。

## 12. M6：概览真实数据 + 房间号体验

- 概览第三卡：校园卡真实余额（大字）+「今日消费 ¥xx」，点击进校园卡页（`CardData.todaySpend` 由本地流水按当天累加）。
- 概览第二卡：有房间号且有读数 → 剩余电量 +「按 7 天均量还能用 x 天」；无房间号 →「点击填写宿舍房间号」；
  有房间号但查不到 →「暂无用电数据」+ 原因小字。
- 概览刷新：课表 / 电费 / 校园卡 / 用户信息 **并行** 拉取（`coroutineScope + launch`），任一失败只影响自己那张卡。
- 宿舍用电页：房间号为空时只显示引导（不发请求、不报错）；提示文案按用户要求写明 6 位规则
  （首位 1，第 2-3 位公寓号，第 4-6 位房间号，如 131602；留学生公寓前缀 236，如 236428），输入记忆在 `EpaySessionStore`。
- 查询无数据（`retcode=0` 无 `restElecDegree`）→ 友好空态「未查询到该房间的用电数据（接口已连接，该房间可能未接入电控系统）」，
  三张图表显示「暂无数据」，不崩溃。
- 电费读数存在时写 `elec_reading`（唯一键 accountId+roomId+date 去重），日用量用相邻两天余额差增量累积。
- `EpayHttp` 逐跳日志改为仅 debug 包打印（`BuildConfig.DEBUG`）。
- 截图：21-overview-m6.png、22-overview-electric-nodata.png、
  19-electricity-no-room.png、20-electricity-no-data.png


## 13. M7：会话过期无感续期（task-10）

### 设计

- **凭据加密**：`data/local/CredentialStore.kt` 用 Android Keystore 生成 AES-256/GCM 密钥（密钥不可导出），
  明文 = 学号 + NUL + 密码，IV+密文 Base64 存 `sdjupocket_credentials`；首次登录成功写入，退出登录删除；
  密钥失效（如锁屏凭据重置）时解密失败自动清空，按无凭据处理。
- **统一会话管理**：`data/session/SessionManager.kt`
  - `Scope.MPORTAL / JWGL / EPAY` 分别对应 mportal SESSION、教务 idToken、aTrust+epay 会话；
  - `run(scope) { block }`：请求前 `isValid` → 无效先静默续期；block 因过期失败再续期并**重试一次**；
  - `ensure(scope)`：只保证会话可用（校园卡/电费仓库在拉取前调用）；
  - 续期 = 用加密凭据跑一次 CAS 登录，重建 mportal 会话 + 教务 idToken + aTrust/epay 会话；
  - `loginMutex` 并发去重（5 秒窗口内已续期则复用）；
  - 只有 CAS PASSERROR/验证码才置 `manualLoginRequired` 并抛 `AuthExpiredException`（UI 才提示重新登录）。
- 接入点：`AuthRepository.refreshUser/login/logout`、`DadaRepository.fetch`、`ScheduleRepository.loadSchedule`、
  `CardRepository.load`、`ElectricityRepository.load`；退出登录不再清课表缓存（`ScheduleRepository.clearTokenState()`）。
- 登录页安全文案改为「账号密码仅加密保存在本机（Android Keystore），用于会话过期时自动续期；退出登录即清除」。

### 真机验证（2026-10-22，Meizu 20）

**静默续期已实测通过**（人为清空本地 idToken + epay 会话后启动 App）：

```
silentRelogin scope=EPAY credentials=true
relogin start scope=EPAY user=0000000000
silentRelogin scope=JWGL credentials=true
relogin ok scope=EPAY
```

结果：`sdjupocket_jwgl.xml` 的 id_token 变回有效 JWT（exp 约 8h 后），
`sdjupocket_epay.xml` 的 logged_in=true、last_login_at 更新，概览/校园卡/课表全部恢复真实数据，
全程无「登录过期」弹窗。截图：23-overview-silent-relogin.png。

**验证中发现并修复的阻塞点**：静默重登时 CAS → mportal 落地会 302 到 `http://mportal.sdju.edu.cn/...`，
而 network security config 原先只放开 card 域 → `UnknownServiceException: CLEARTEXT ... mportal`，续期直接失败。
已改为对 `sdju.edu.cn` 及子域放开 cleartext（明文跳转只带 Location，业务请求仍全 https），
见 `res/xml/network_security_config.xml` 注释。

**调试可观测性**：部分机型（魅族）屏蔽应用 logcat，新增 `data/session/DebugTrace.kt`，
仅 debug 包写 `filesDir/session_debug.log`（凭据解密结果 / CAS 成败 / 依赖会话重建结果），release 不落文件。

**Keystore 凭据**：登录后 `shared_prefs/sdjupocket_credentials.xml` 仅一段 173 字节 Base64 blob，
无明文学号/密码；登录页文案见截图 25-login-keystore-hint.png。
退出登录清除凭据待补测。

## 14. M7：课表离线可用（task-11）

### 设计

- **SQLite 落库**：AppDatabase 升级 v2（**只建新表，不 drop 旧表**），新增
  `course_cache(id, accountId, term, fetchedAt, payloadJson)`，唯一键 `accountId+term`；
  课表原始 JSON 原样保存，**不设 TTL**；老版本 SharedPreferences 缓存首次读取时一次性迁移进 SQLite。
- **读取顺序**：内存 -> SQLite（无论多旧先渲染）-> 网络刷新；网络失败但有缓存时返回缓存
  （`ScheduleLoadResult.fromCache = true` + error 原因），页面显示「离线数据 · 更新于 MM-dd HH:mm」。
- **登出不清课表**：`AuthRepository.logout()` 只调用 `ScheduleRepository.clearTokenState()`（清 idToken/内存），
  SQLite 缓存按 accountId 保留；重新登录同一账号后立即可用；换账号按 accountId 读取。
- 概览今日课表同样「先缓存后刷新」，并在卡片里显示离线小字。
- 会话过期时由 task-10 的 SessionManager 静默续期；续期成功后台刷新并静默替换，失败则保留缓存。

### 真机验证（2026-10-22，Meizu 20）

- **v1 → v2 升级后数据完好**：`sqlite user_version=2`，新增 `course_cache` 表（1 行，term=2026-2027-1，
  payload 144 KB，由旧 SharedPreferences 缓存迁移并刷新）；`card_tx` 20 条、`balance_snapshot` 1 条均保留。
- **会话过期时缓存先渲染**：清空 idToken 后启动，概览今日课表直接显示缓存 + 「离线数据 · 更新于 10-22 17:36」，
  课表页同样有该行小字；期间不空白、不报「登录过期」。
- 随后 SessionManager 静默续期成功，自动刷新替换缓存、离线小字消失（见 §13）。
- 完全断网（飞行模式）端到端截图待补：本轮在 Wi-Fi adb 设备上开飞行模式会直接断开 adb，
  后续改用「global http_proxy 指向不可用地址」模拟离线再补拍。

## 15. 宿舍用电：微信「i电机」兜底入口

电费接口 `/openservice/miniprogram/*`（queryroominfo / elecflow/list）需要
`sw-authorization: Bearer <JWT>`，而该 JWT 只能由微信小程序 `wx.login` 的 code 换取（见 docs/API-NOTES-elec.md），
第三方 App 无法自动续期。因此宿舍用电页右上角增加「微信查看」入口：
尝试 `weixin://dl/business/?appid=wxc32a5fd3f25dafaa&path=pages%2FelecQuery%2FelecQuery` 拉起「i电机」小程序，
失败（未装微信 / scheme 不支持）Toast 提示手动打开微信搜索「i电机」。
页面本身仍保留房间号输入、无数据空态与三张图表空态。

## 16. 体验收尾：错误文案友好化 + 账号页文案

- **统一错误映射**：新增 `data/repository/ErrorMessages.kt`
  - `friendly(Throwable?)`：ConnectException / SocketTimeout / UnknownHost / NoRouteToHost → 「网络不可用，显示的是本地缓存」；
  - `text(String?)`：只有异常文本时按关键字（failed to connect / timeout / unknownhost / sslhandshake ...）映射为「网络不可用，请检查网络」；
  - 接入 SessionManager（静默续期失败）、ScheduleRepository、概览/课表/达达码/校园卡/电费/登录各 ViewModel；
    原始异常只进 debug trace，不再直接显示在卡片上。
- **账号页文案**：「登录信息」页底部改为「退出登录会清除本机会话与加密凭据；课表、消费等本地缓存会保留，
  重新登录同一账号仍可查看。」（截图 26-account-logout-copy.png）
- **断网模拟方式**：用 `adb shell settings put global http_proxy 127.0.0.1:1` 模拟离线（不要开飞行模式，会断 Wi-Fi adb），
  截图 24-overview-offline-friendly.png（离线小字 + 电量卡友好提示 + 校园卡缓存余额）。

### 已知限制 / 未决

- compileSdk 被迫为 37（需求原为 36），根因是 Miuix 0.9.x 的 aar-metadata。
- `android.newDsl=false` 是临时兼容方案，AGP 10 会移除；升级时要迁移到 AGP 内置 Kotlin。
- 未做 release 签名配置；release 构建默认未签名。
- 底栏图标为手绘几何图形，后续可替换为设计稿图标。

### 断网模拟后的清理（重要坑）

`settings put global http_proxy 127.0.0.1:1` 会同时写入三个键，**只清 `http_proxy` 不够**，
残留的 `global_http_proxy_host=127.0.0.1` 会让 App 一直处于「网络不可用」：

```bash
adb shell settings delete global global_http_proxy_host
adb shell settings delete global global_http_proxy_port
adb shell settings delete global global_http_proxy_exclusion_list
adb shell settings put global http_proxy :0
# 验证：host 应为空、port 为 0
adb shell settings get global global_http_proxy_host
adb shell settings get global global_http_proxy_port
```
## 17. M9b：宿舍用电接入 i电机（LSPosed 模块桥接）

### 实现

- `data/remote/elec/ElecWxClient.kt`：`/openservice/wechatauth/token`（code->JWT）、
  `/openservice/miniprogram/queryroominfo`（剩余电量）、`/openservice/miniprogram/elecflow/list`（每日用电）。
- `data/local/ElecTokenStore.kt`：token / 过期时间 / 模块心跳 / 广播 ts 防重放 / 最近错误。
- `data/remote/elec/ElecCredentialReceiver.kt`：manifest 注册的 exported receiver，
  HMAC-SHA256 验签 + 10 分钟时间窗 + ts 严格递增；收到 code 主动换 JWT；心跳 5 分钟内视为模块激活。
- `data/remote/elec/ElecApiDataSource.kt`：把 queryroominfo + 3 个月 elecflow 转成 `ElectricityPayload`（每日余额由「今日剩余电量 + 之后每日用量」反推）。
- `ElectricityRepository`：数据源优先级 **i电机 -> aTrust/epay 备用 -> 本地 SQLite 缓存**；`ElectricityData` 增加 `source/moduleActive/tokenStatus/tokenExpiresInMillis/elecError`。
- `ElectricityScreen`：新增「模块/令牌状态卡」：i电机 已连接（含令牌剩余时间）/ 令牌有效但查询失败 / 令牌过期（打开 i电机）/ 模块已激活但无令牌 / 无模块提示。
- `AndroidManifest.xml`：新增 `ElecCredentialReceiver`（exported=true，两个 action）。

### 本地验证（adb 模拟模块广播）

用 Python 生成与模块一致的 HMAC，然后：

```bash
adb shell am broadcast -a com.sh1roko.sdjupocket.ACTION_ELEC_MODULE_READY -p com.sh1roko.sdjupocket \\
  --es payload '{"token":"","code":"","ts":<ts>}' --es sig '<hmac>'
```

已验证：
- 无任何广播 -> 电费页显示「实时用电需要 LSPosed 模块」+ 微信查看；
- 心跳广播 -> 「LSPosed 模块已激活」，等待令牌；
- 伪造 token 广播（通过验签）-> 「电费令牌有效，剩余 1 小时 59 分钟」，请求真实打到 xncard 返回 HTTP 403，
  UI 只显示「令牌无效或已过期，请在微信打开 i电机 获取新令牌」（原始响应体只进 debug trace）。

截图：27-elec-no-module.png、
28-elec-module-ready.png、
29-elec-token-valid-403.png。

### 待真机验证（等模块 APK 一起）

- 模块 hook 微信拿到真实 code -> 自动换 JWT -> 显示真实剩余电量（约 136 度）与每日用电；
- 令牌过期 2h 后重新打开微信小程序 -> 模块再次广播 -> 自动恢复。
### 投递可靠性：广播 + ContentProvider 双通道

- 实测：App 进程存活时广播可用（真机上模块心跳成功到达）；但 App 进程被回收后，
  广播不会拉起应用（Android 14 cached-app broadcast deferral / 厂商后台限制），token 会丢。
- 因此新增 `ElecCredentialProvider`（authority `com.sh1roko.sdjupocket.elec`，exported）：
  模块通过 `ContentResolver.call(uri, "push", null, bundle)` 推送同样的 payload+sig，
  Provider 会按需拉起 App 进程；校验逻辑与广播共用 `ElecCredentialVerifier`。
- 真机验证：`am kill` 杀掉 App 进程后，`content call` 推送 -> `accepted=true`、
  进程被拉起、token 写入 `sdjupocket_elec.xml`。
- 另支持 `b64:<base64(JSON)>` 形式的 payload，便于 adb/content 等对引号不友好的通道测试。
