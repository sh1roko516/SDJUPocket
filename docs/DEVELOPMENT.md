# 口袋电机开发手册

本手册面向首次接手项目的 Android 开发者，覆盖本地构建、代码入口、数据来源与回归方式。日常修改遵循[开发规范](DEVELOPMENT-STANDARDS.md)，提交和问题反馈见[贡献指南](../CONTRIBUTION.md)。

## 1. 搭建环境

| 项目 | 仓库当前配置 | 来源 |
| --- | --- | --- |
| Gradle | 9.6.1，使用仓库 Wrapper | [gradle-wrapper.properties](../gradle/wrapper/gradle-wrapper.properties) |
| JDK | 21，可使用 Android Studio 自带的 JBR 21 | [gradle.properties](../gradle.properties) |
| Android Gradle Plugin / Kotlin | 9.4.1 / 2.4.20，Compose 编译插件与 Kotlin 同版 | [版本目录](../gradle/libs.versions.toml) |
| Android SDK | 最低 API 26，目标 API 36，编译 API 37 | [app/build.gradle.kts](../app/build.gradle.kts) |
| JVM 字节码 | Java 和 Kotlin 均为 17。Core library desugaring 负责支持低版本上的所需 Java 库 API | [app/build.gradle.kts](../app/build.gradle.kts) |
| UI | Jetpack Compose，Miuix 0.9.4，由其 Android 依赖解析 Compose 组件 | [版本目录](../gradle/libs.versions.toml) |
| 应用入口 | `com.sh1roko.sdjupocket/.MainActivity` | [AndroidManifest.xml](../app/src/main/AndroidManifest.xml) |

1. 用 Android Studio 打开包含 `settings.gradle.kts` 的仓库根目录，设置 Gradle JDK 为 21。通过 SDK Manager 安装 Android SDK Platform 37、Platform-Tools 和 AGP 所选的 Build Tools。当前 Windows SDK 的平台包标识为 `platforms;android-37.0`。
2. 让 Android Studio 生成本机 `local.properties`，或者自行设置 `sdk.dir`。首次同步需下载 Wrapper 和 Maven 依赖。镜像顺序、Google Maven 与 Maven Central 的回退配置见 [settings.gradle.kts](../settings.gradle.kts)。
3. 仓库当前 `org.gradle.java.home` 指向 Windows 下 Android Studio 的默认 JBR 目录。安装位置不同时，用命令行 `-Dorg.gradle.java.home=...` 或用户级 Gradle 配置指定本机 JDK 21。提交前保留仓库通用配置，避免把个人机器路径带入变更。

### PowerShell

```powershell
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
.\gradlew.bat "-Dorg.gradle.java.home=$env:JAVA_HOME" --version
.\gradlew.bat "-Dorg.gradle.java.home=$env:JAVA_HOME" :app:assembleDebug
```

### macOS、Linux 与 Git Bash

```bash
export JAVA_HOME="/path/to/jdk-21"
./gradlew "-Dorg.gradle.java.home=$JAVA_HOME" --version
./gradlew "-Dorg.gradle.java.home=$JAVA_HOME" :app:assembleDebug
```

构建产物位于 `app/build/outputs/apk/debug/app-debug.apk`。连接设备后安装并启动，可在多个设备同时连接时用 `-s SERIAL` 选定测试设备。

```bash
adb devices -l
adb -s SERIAL install -r app/build/outputs/apk/debug/app-debug.apk
adb -s SERIAL shell am start -n com.sh1roko.sdjupocket/.MainActivity
```

Debug 与 Release 共用应用 ID。设备已有其他签名的安装包时，覆盖安装会失败。重要数据仍在设备上时，优先使用专用测试设备或保留现有签名。编译失败先确认 `--version` 输出的 Launcher JVM 与 Daemon JVM、SDK 平台、依赖镜像状态。所有依赖已缓存后，可以追加 `--offline`。现有 AGP 兼容开关和历史构建排障见[构建记录](BUILD.md)。

## 2. 代码结构与数据流

工程包含一个发布模块 `:app`。`tools/` 存放辅助工具，`docs/` 存放工程说明、历史里程碑与截图。应用 Kotlin 和 Java 主代码以 `app/src/main/java/com/sh1roko/sdjupocket/` 为主，运行时适配和 LSPosed 入口还涉及清单及 `app/src/main/resources/META-INF/xposed/`。

| 入口 | 职责 |
| --- | --- |
| `PocketMotorApp`、`di/ServiceLocator` | 主应用初始化，组装数据库、网络客户端、数据仓库与会话管理 |
| `MainActivity`、`ui/theme/Theme` | 边到边布局、配色、壁纸与系统栏外观 |
| `ui/screen/MainScreen` | 登录入口、五个底栏标签、二级页面和登录周期的 ViewModel 作用域 |
| `ui/screen/`、`ui/component/` | Compose 页面、公共卡片、设置行、图表、导航栏与无障碍交互 |
| `ui/viewmodel/` | 把用户事件转换成异步操作，合并数据与加载、离线、失败状态，通过 `StateFlow` 发布 |
| `data/repository/` | 缓存读写、来源选择、并发合并与数据聚合 |
| `data/remote/`、`data/session/` | 服务访问、解析、会话恢复和错误分类。各服务保有独立的授权数据 |
| `data/local/`、`data/local/db/` | 本地凭据、偏好、壁纸、SQLite 表与迁移 |
| `data/runtime/`、`xposed/` | 实验性用电运行时桥接和旧版可选的微信桥接 |
| `app/src/test/` | 不依赖账号和设备的本地 JVM 测试 |

```mermaid
flowchart LR
    UI[Compose 页面] --> VM[ViewModel]
    VM --> Repo[业务仓库]
    Repo --> DB[SQLite 与本地存储]
    Repo --> Session[校园会话管理]
    Session --> Campus[学校服务客户端]
    Repo --> Campus
    VM --> Study[学习通网页客户端]
    VM --> Runtime[可选的用电运行时接口]
    Study --> Web[学习通官方会话与只读列表]
```

Compose 负责收集并渲染状态。业务网络与存储从 ViewModel 进入，一般经 Repository。学习通目前由 `StudyViewModel` 直接调用 `StudyWebClient`，网页字段和校验逻辑集中在 `StudyWebParser`。单模块下通过 `ServiceLocator` 组装主要依赖，登录周期内的页面 ViewModel 在校园退出时释放。二级页面关闭后回到打开它的标签。

## 3. 模块开发入口

### 校园登录与应用锁

- `LoginViewModel` 启动 `AuthRepository.login`，后者通过 `CasClient` 及 `MportalClient` 建立校园会话。`SessionStore` 存门户会话和登录身份，`CredentialStore` 使用 Android Keystore 保护供静默续期使用的凭据。
- `SessionManager.Scope` 分别处理 `MPORTAL`、`JWGL` 与 `EPAY`。它区分不同服务的有效性和认证错误，对允许的过期场景执行续期与重试。网页登录过期、缺少凭据和普通网络失败需要各自的恢复路径。
- 退出校园登录由 `AuthRepository.logout` 协调，清理校园会话与加密凭据、导入用电运行时的授权状态、教务令牌和 epay 会话。账号绑定的业务缓存留在本机。学习通关联标记随校园会话清理，显示和刷新依赖当前校园账号的关联状态。
- `AppLockGate`、`SettingsStore`、`ui/screen/security/` 负责 PIN 和生物识别。应用锁保护本机界面，校园和学习通的会话有各自独立的生命周期。

### 概览、课表与达达码

- 概览的课表、用电和校园卡刷新由 `OverviewViewModel` 并行编排。作业卡与学习页共用 `StudyViewModel` 的待交列表和截止判定，点击直接打开作业栏。各卡片独立呈现错误或缓存。调整入口时同时检查内容溢出、玻璃底栏和从详情返回后的状态。
- 课表由 `ScheduleRepository` 经 `JwglClient` 与 `ScheduleParser` 获取与解析，先用当前账号的内存或 SQLite 缓存渲染，再更新网络数据。`ScheduleModels.kt` 中的 `Semester` 和节次配置影响星期、周次和跨节次布局。目前 `firstMonday` 为 2026-09-14，学期长度为 18 周，跨学期维护时需核对学校校历和历史缓存。
- `DadaRepository` 使用门户会话读取付款码，`DadaViewModel` 管理轮询与失效，`DadaCodeScreen` 在可见且已恢复时启用屏幕常亮与亮度增强。修改任何轮询或页面生命周期时，验证离开、后台恢复和请求失败后旧码的状态。

### 学习通

- 在「学习 → 账号」打开学习通官方登录页。WebView 提供登录界面，应用通过课程读取验证会话并关联当前校园账号。登录 WebView 的缩放和滚动适配集中在 `StudyAccountScreen`。
- `StudyWebClient` 分别读取课程目录、作业和考试，限定读取时的 HTTPS 主机及重定向。课程目录用来补齐列表中的课程名。作业或考试解析失败可以与另一部分独立显示。
- `StudyWebParser` 识别作业的状态、真实截止时间及可用的倒计时。倒计时推算的日期标注「预计截止」。已提交、已截止、缺少截止与倒计时的条目从待交视图剔除。考试读取网页已有的标题、课程、时间和状态。
- 列表当前只保留在登录周期内的内存状态。已连接账号启动后仍需重新读取列表，网络失败时可保留本次进程内上一次成功结果。底部按钮优先启动学习通 Android 应用，失败时尝试打开官方网页版。

### 校园卡与宿舍用电

- 校园卡由 `CardRepository`、`EpayCardDataSource` 和 `EpaySession` 访问学校一卡通，经 aTrust 建立会话。消费统计以本机保存的近期流水为准，页面说明统计范围。
- 宿舍用电的读取入口是 `ElectricityRepository`。概览和独立详情可先读当前账号与房间的缓存。远端优先使用可用的电费接口会话，失败或不可用时回落 epay，最终仍可显示同一账号与房间的本地记录。微信查看为独立回落入口。
- `RuntimeApkImporter` 和 `ElectricityRuntime` 界定用户自备组件的导入与生命周期。`ElectricityLoginViewModel` 管理扫码、等待、取消和清除会话，取得电费凭据后通过校园账号核对再关联。配置页与查询页分开，退出用电登录与移除运行时是两个操作。
- M12 已在 Android 15 模拟器完成导入、扫码、查电量和冷启动刷新。用户也在 MEIZU 20（Android 16、arm64）验证了运行时导入和电量查询。普通 Release 包通过构建，Release 页内登录、升级回滚、双账号和双房间并发、真实历史流水对照与 24／48／72 小时会话状态仍待补测。详情见 [M12 实施与审阅记录](M12-REVIEW.md)。

### 外观与导航

- `SettingsStore` / `SettingsViewModel` 管理系统、浅色、深色模式、壁纸不透明度与顶底栏开关。`WallpaperStore` 在本机读取用户选图并处理 EXIF、尺寸和写入失败，使用 `noBackupFilesDir` 中的 `AtomicFile`。
- `WallpaperSurface` 同时绘制到应用根背景和模糊栏采样层。`pageBackgroundColor()` 给各 Scaffold 提供正确的纯色或透明背景。配色取自 Miuix，卡片和页面使用不同的容器色。
- `MainScreen` 负责普通底栏、毛玻璃与悬浮液态玻璃的选择。应用在不支持渲染特效的设备上使用降级样式。检查横屏、大字体、手势导航和内容最后一项能否滚到悬浮底栏上方。详情页可复用 `PageContent`、`SubPageScaffold` 和设置组件处理边距。
- `PageTransitions` 提供方向一致的标签横移和父子页面进出效果。主标签共用一条标题栏与正文的过渡进度，底栏保持导航位置。退场页面停止接收点击和无障碍焦点，达达码按当前标签停止轮询并恢复亮度。

### 校园地图

- 「更多 → 生活服务 → 校园地图」使用学校可视化位置服务公开提供的室外 GeoJSON 和地点数据。临港、闵行分别对应地图 1、2。首次打开地图页时并行准备两个校区，底图和地点位置分别原子写入 `noBackupFilesDir/campus-maps/`，供后续离线使用。[学校位置服务](https://gis.sdju.edu.cn/cmipsh5/#/)
- `CampusMapStore` 通过独立的无账号请求下载地图与地点。地点缓存只记录名称、坐标和图标类别。`CampusMapCanvas` 在本机绘制道路、建筑、地物、树列、球场和地点符号。进入页面后使用前台位置权限和设备方向传感器更新标记，离开页面或转入后台时停止监听。实际位置与朝向保存在页面内存。
- 地图按视口裁掉不可见的地物，树木按固定网格随缩放抽样，单次绘制最多 160 棵。定位标记独立绘制，朝向变化无需重绘底图。右下角的定位按钮回到当前标记，定位在另一校区时会先切换校区。

## 4. 持久化与配置边界

`AppDatabase` 当前为 `sdjupocket.db` v3。缓存键与读取条件应同时核对，业务查询只按自身键取数据。

| 表 | 关键字段或唯一键 | 用途 |
| --- | --- | --- |
| `account` | `studentNo` | 将校园账号映射到内部 `accountId` |
| `course_cache` | `accountId + term` | 课表原始 JSON 与采集时间，v2 新增 |
| `elec_reading` | `accountId + roomId + date` | 房间每日用量和余额，v3 允许余额为 `null` |
| `card_tx` | `accountId + txId` | 消费、充值等流水防重 |
| `balance_snapshot` | `accountId + date` | 校园卡日余额快照 |

用电与课表的缓存采集时间和当前时间含义不同。`0` 表示服务确实提供了零值，`null` 或缺失值表示该项未知。SQLite 缓存的备份行为以实际 XML 和 Android 平台规则为准，数据库当前没有被规则显式排除。已通过备份规则排除校园和相关服务会话、加密凭据、调试会话日志以及学习通 WebView 目录。导入运行时与壁纸位于应用的不备份目录。 [传统备份规则](../app/src/main/res/xml/backup_rules.xml) · [云备份与换机规则](../app/src/main/res/xml/data_extraction_rules.xml)

## 5. 验证和构建产物

```bash
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease
```

PowerShell 用 `.\gradlew.bat` 运行同样的任务。单测报告在 `app/build/reports/tests/testDebugUnitTest/`，Lint 报告在 `app/build/reports/lint-results-debug.html`。Release 启用 R8 和资源压缩，默认生成 `app/build/outputs/apk/release/app-release-unsigned.apk`。有授权的发布者在本机或 CI 使用独立签名配置，再验证实际待发产物。

分支推送到 GitHub 后，Android CI 自动运行以上检查和构建任务。成功后可从该次运行的 **Artifacts → SDJUPocket-APKs** 下载 Debug APK 和未签名的 Release APK。 [工作流配置](../.github/workflows/android-ci.yml)

| 改动 | 建议覆盖 |
| --- | --- |
| 登录与会话 | 正常登录、凭据或会话失效、退出后旧请求返回、一个账号退出后换另一个账号，观察状态和缓存归属 |
| 概览与课表 | 冷启动缓存、断网、跨周与跨节次、各卡片刷新失败、离开详情返回原标签 |
| 达达码 | 前台轮询、离开页面恢复亮度、后台恢复，以及失效或刷新失败时旧码消失 |
| 宿舍用电 | 两个房间切换、并发刷新、零值和缺失值、离线重开、导入失败恢复及分别退出授权和移除组件 |
| 学习通 | 横竖屏登录、授权切换、会话过期、无课程或考试、缺字段、长课程名、临期边界和两个排序方式 |
| 校园卡 | 空流水、充值、退款或异常金额、重复刷新、账号隔离及离线余额快照 |
| 外观与组件 | 浅色、深色、无壁纸、壁纸不透明度 0% 和非零值、低版本降级、悬浮底栏、手势返回和大字体 |

常见定位顺序为确认设备和变体，确认入口、账号及房间归属，再检查页面状态、缓存时间和服务错误分类。遇到请求失败，优先用脱敏的状态和最小模拟样本复现。`tools/recon/` 和 M 系列文档适合阅读历史背景，实际接口与验收状态以对应客户端、已提交测试和专项记录为准。
