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

[模块依赖与宿主接线](FOUNDATION.md)列出直接依赖、账号作用域、替换资讯源的示例，以及应用层还保留哪些全局访问。

Android 发布模块 `:app` 组装各业务契约、内置服务和 [`:platform:runtime`](../platform/runtime/build.gradle.kts)。运行时对外暴露 [`:platform:api`](../platform/api/build.gradle.kts)。`tools/` 存放辅助工具，`docs/` 存放工程说明、历史里程碑与截图。应用 Kotlin 和 Java 主代码以 `app/src/main/java/com/sh1roko/sdjupocket/` 为主，运行时适配和 LSPosed 入口还涉及清单及 `app/src/main/resources/META-INF/xposed/`。

| 入口 | 职责 |
| --- | --- |
| `PocketMotorApp`、`di/ServiceLocator` | 主应用初始化，组装数据库、网络客户端、数据仓库与会话管理 |
| `MainActivity`、`ui/theme/Theme` | 边到边布局、配色、壁纸与系统栏外观 |
| `ui/screen/MainScreen` | 登录入口、五个底栏标签、二级页面和登录周期的 ViewModel 作用域 |
| `ui/screen/`、`ui/component/` | 业务页面、图表、导航栏与无障碍交互 |
| `ui/viewmodel/` | 把用户事件转换成异步操作，合并数据与加载、离线、失败状态，通过 `StateFlow` 发布 |
| `data/repository/` | 缓存读写、来源选择、并发合并与数据聚合 |
| `data/remote/`、`data/session/` | 服务访问、解析、会话恢复和错误分类。各服务保有独立的授权数据 |
| `data/local/`、`data/local/db/` | 本地凭据、偏好、壁纸、SQLite 表与迁移 |
| `data/mapping/` | 教务缓存行与展示模型、资讯标题 JSON 与列表之间的双向转换 |
| [`:contracts:notice`](../contracts/notice/build.gradle.kts) | 纯 Kotlin/JVM 的栏目、地址规则、标题索引、受限附件和读取接口 |
| [`:contracts:schedule`](../contracts/schedule/build.gradle.kts) | 课表、显示规则、学期快照与本地读取契约 |
| [`:contracts:study`](../contracts/study/build.gradle.kts) | 作业、考试、截止时间、只读会话和提醒摘要接口 |
| [`:contracts:station`](../contracts/station/build.gradle.kts) | 待取件数、读取状态、一次性查询和单调时钟，不含包裹明细 |
| [`:contracts:electricity`](../contracts/electricity/build.gradle.kts) | 抄表记录、当前房间本地读取、用电查询和结果模型 |
| [`:contracts:card`](../contracts/card/build.gradle.kts) | 校园卡余额、交易和分页模型，账本与查询接口 |
| [`:contracts:seats`](../contracts/seats/build.gradle.kts) | 场地、时段、可用座位、个人记录及查询接口 |
| [`:contracts:map`](../contracts/map/build.gradle.kts) | 底图几何、地点、图层来源与离线读写接口 |
| [`:adapters:chaoxing`](../adapters/chaoxing/build.gradle.kts) | 课程目录、作业、考试页面解析与备用入口 |
| [`:adapters:taobao`](../adapters/taobao/build.gradle.kts) | 淘宝页面地址与运单号约束、待取件数校验 |
| [`:adapters:sdju-academic`](../adapters/sdju-academic/build.gradle.kts) | [独立教务适配器](#上海电机学院数据适配器)的固定版本源码与测试，负责考试、成绩、培养方案和教务菜单解析 |
| [`:adapters:sdju-schedule`](../adapters/sdju-schedule/build.gradle.kts) | [独立课表适配器](#上海电机学院数据适配器)的固定版本源码与测试，负责查询月份、课程与校历解析、旧记录压缩 |
| [`:adapters:sdju-notice`](../adapters/sdju-notice/build.gradle.kts) | [独立资讯适配器](#上海电机学院数据适配器)的固定版本源码与测试。只依赖资讯契约及解析库 |
| [`:adapters:sdju-card`](../adapters/sdju-card/build.gradle.kts) | 校园卡成功交易、金额方向、分页与部分成功处理 |
| [`:adapters:sdju-epay`](../adapters/sdju-epay/build.gradle.kts) | 解析 epay 的余额、交易记录与电费查询响应，不依赖 SDK |
| [`:adapters:sdju-electricity`](../adapters/sdju-electricity/build.gradle.kts) | 房间识别、抄表流水分页与用电读数归并 |
| [`:adapters:sdju-seats`](../adapters/sdju-seats/build.gradle.kts) | 座位与研讨室只读查询、开放时段、预约与违约记录 |
| [`:adapters:sdju-map`](../adapters/sdju-map/build.gradle.kts) | 公开校园底图、校园地点与旧缓存格式解析 |
| [`:contracts:academic`](../contracts/academic/build.gradle.kts) | 教务考试、成绩、学期绩点与培养方案模型，分栏缓存和在线来源接口 |
| [`:features:study`](../features/study/build.gradle.kts) | 并发查询与分批展示、排序与临期摘要、续期与本地提醒，独立登记学习页面 |
| [`:features:station`](../features/station/build.gradle.kts) | 待取摘要读取和跨窗口复用，独立登记驿站入口与件数卡片 |
| [`:features:electricity`](../features/electricity/build.gradle.kts) | 电表与备用来源选择、每日用量和预计天数、历史补录、详情页与电量卡片登记 |
| [`:features:card`](../features/card/build.gradle.kts) | 合并在线同步请求、流水分组与分页、历史补录、详情页与余额卡片登记 |
| [`:features:seats`](../features/seats/build.gradle.kts) | 校验开放日期、场馆与时段，按查询类型读取场地和记录，登记座位预约页 |
| [`:features:map`](../features/map/build.gradle.kts) | 先读本地底图和地点，按校区与图层复用结果，登记地图页 |
| [`:features:academic`](../features/academic/build.gradle.kts) | 分栏快照、重复刷新合并、成绩回填及恢复版本检查 |
| [`:features:schedule`](../features/schedule/build.gradle.kts) | 账号级课表服务，装配本地来源和可选的联网刷新，按实际教学周读取相邻学期 |
| [`:features:notice`](../features/notice/build.gradle.kts) | 资讯能力注册、账号级分页服务、列表与正文阅读器，校内来源可选 |
| [`:core:common`](../core/common/build.gradle.kts) | 共享的 JSON 结构检查、组件初始化失败处理。JVM 测试显式提供 `org.json`，Android 运行时使用系统实现 |
| [`:core:designsystem`](../core/designsystem/build.gradle.kts) | Miuix 主题、卡片、设置行、模糊栏、返回动效与加载反馈，不读取账号和外观偏好 |
| [`:core:network`](../core/network/build.gradle.kts) | 纯 JVM 模块。提供逐跳请求策略及可取消、限制响应大小的传输实现 |
| [`:core:storage`](../core/storage/build.gradle.kts) | Android 库。提供 SQLite 事务、原子文件替换及设备密钥加解密 |
| `data/runtime/`、`xposed/` | 实验性用电运行时桥接和旧版可选的微信桥接 |
| `app/src/test/` | 不依赖账号和设备的本地 JVM 测试 |
| [`contracts/schedule/src/main/kotlin/`](../contracts/schedule/src/main/kotlin/com/sh1roko/sdjupocket/data/model) | 学期、教学周、课程、索引和规则计算，沿用 `com.sh1roko.sdjupocket.data.model` 包名 |

```mermaid
flowchart LR
    UI[Compose 页面] --> VM[ViewModel]
    VM --> Repo[业务仓库]
    Repo --> DB[SQLite 与本地存储]
    Repo --> Session[校园会话管理]
    Session --> Campus[学校服务客户端]
    Repo --> Campus
    VM --> Schedule[课表服务]
    Schedule --> Local[教务缓存与手动、ICS 或表格 来源]
    Local --> DB
    Schedule --> Table[学校课表适配器]
    Table --> Monthly[宿主按月查询]
    Monthly --> Session
    VM --> Academic[教务查询服务]
    Academic --> Snapshot[教务分栏缓存]
    Snapshot --> DB
    Academic --> School[上海电机学院教务适配器]
    School --> Transport[教务专用网页会话]
    Transport --> Campus
    VM --> Notices[资讯阅读服务]
    Notices --> NoticeCache[本机加密标题索引]
    Notices --> NoticeSource[学校资讯适配器]
    NoticeSource --> Guest[匿名公开列表]
    NoticeSource --> Portal[校内资讯会话]
    Portal --> Session
    VM --> Learning[学习通查询服务]
    Learning --> Study[学习通网页客户端]
    Learning --> Reminders[本地作业提醒摘要]
    VM --> Power[宿舍用电查询]
    Power --> Meter[宿主房间查询与本地读数]
    Meter --> DB
    Meter --> SDJU[学校抄表与一卡通适配器]
    VM --> Card[校园卡查询]
    Card --> Ledger[宿主账本]
    Ledger --> SDJU
    Ledger --> DB
    UI --> Seat[宿主预约入口]
    Seat --> Query[座位与研讨室查询服务]
    Query --> SeatAdapter[学校预约适配器]
    SeatAdapter --> SeatSession[宿主查询会话]
    Seat --> Form[学校预约表单]
    VM --> Maps[校园地图读取服务]
    Maps --> Geometry[学校地图适配器]
    Maps --> Files[宿主离线文件]
    UI --> Location[前台定位和朝向]
    VM --> Payment[宿主达达码与通知]
    Payment --> Runtime[可选的微信小程序授权与续期]
    Meter --> Runtime
    Study --> Web[学习通官方会话与只读列表]
```

Compose 负责收集并渲染状态。课表、资讯、[学习通、教务、用电、校园卡、预约和地图](FOUNDATION.md#账号服务的装配)、[驿站件数](FOUNDATION.md#驿站只共享件数)通过各自的契约读取数据。其他页面可直接使用宿主仓库。网页认证与加密凭据留在宿主，学习通网页字段和校验逻辑集中在 `StudyWebParser`。应用通过 `ServiceLocator` 组装主要依赖，登录周期内的页面 ViewModel 在校园退出时释放。二级页面关闭后回到打开它的标签。

### 网络、存储与备份的边界

- 在应用层选择网络配置。门户客户端使用持久化 Cookie 和登录代次检查，aTrust 使用单独的逐跳 Cookie 拦截器。手动 Cookie 仅对允许的 HTTPS 来源生效，网关可以为指定的业务站点写入会话。新增认证头时检查 `Http.kt` 中跨来源移除的字段，并扩展 `HttpProfileTest`。
- `NoticeRegistration.reader` 声明阅读服务，`inbox` 提供页面和快捷动作。`ServiceLocator.notices` 用同一学校绑定提供目录、模型、外链和阅读服务。窗口各用一个 `NoticeHost`，同校、同账号且处于同一次启用和访问期间的窗口共享查询。标题优先读本地，再异步刷新。退出、切换登录、切校或停用模块后，旧标题、分页、图片及 PDF 不再有效。参见[资讯注册和读取流程](FOUNDATION.md#从资讯页面追到账号服务)。
- `NoticeDirectory` 提供可用栏目及其名称、顺序和地址规则。`SdjuPublicNotices` 和 `SdjuCampusNotices` 负责解析，宿主持有 `NoticeWeb` 和 `NoticeIndexAdapter`。原有离线标题归上海电机学院，其他学校有各自的缓存空间。恢复阅读时从对应学校和栏目重新匹配文章，系统恢复状态中不保存标题、正文或 URL。正式应用目前只登记上海电机学院。
- `NoticeWeb` 为每个账号会话分别装配公开和认证传输。`NoticeRequests` 逐跳检查来源，公开内容并行读取，首次进入校内站点或公开重定向入口时取得互斥锁，直到整条链结束。等待锁和请求返回后重新检查账号，凭据只在获取时短暂持有账号锁。用 `NoticeRequestsTest` 模拟跳转和过期续期，无需真实账号。
- 资讯、地图和预约查询通过 `BoundedTransport` 读取有限大小的正文。对没有长度头的响应也检查实际长度。持久化会话依赖调用线程上的登录代次，不能直接将这些同步调用改成 OkHttp 异步回调。`:core:network:test` 使用本机回环端口验证断流、超时、取消和超限。
- 数据库仍由 `AppDatabase` 统一打开并升级。`writeTransaction` 复用调用方连接，事务块内不挂起，异常回滚，成功后再通知观察者。`replaceContents` 调用方负责串行化，输出流交给 AtomicFile 结束写入。设备密钥别名、关联数据和偏好键由各存储调用方决定。
- `ServiceLocator.backupRepository` 装配课表和壁纸适配器。`ScheduleArchive` 负责预检与字段转换，`BackupDatabase` 负责账号绑定和冲突合并。`WallpaperArchive` 在同一暂存作用域中准备图片并返回安装动作，仅在数据库合并成功且账号代次仍有效时执行。文件与数据库各自提交，壁纸通过已有的完成标记续装。`RestoreReport` 分项记录恢复结果，取消信号继续向上传递。
- 课表读盘或请求网络之前从 `ScheduleMemory` 取得当前账号与学期的缓存项。合并事务成功后，在同一账号锁内移除发生变化的学期。旧任务发布前检查缓存项身份，避免迟到的请求覆盖已恢复数据。重复导入或事务回滚应当保留缓存，只有规则确实写入时才发出规则更新通知。

### 内置模块的装配和生命周期

[模块接口](../platform/api/src/main/kotlin/com/sh1roko/sdjupocket/platform/api/PocketModule.kt)供同一构建内的可信代码使用。宿主通过 [`assembleModules`](../app/src/main/java/com/sh1roko/sdjupocket/di/ModuleAssembly.kt) 显式传入实现。当前默认列表为空，应用启动时不创建此运行时。`permissions` 仅预留声明，具体服务仍须自行校验账号和权限。

1. 用 `Descriptor` 声明模块及能力。ID 使用小写字母开头的点分段，例如 `campus.notice.read`。`Key` 绑定独立接口，避免泛型擦除。`Need` 的能力版本范围左闭右开，与模块版本独立。描述符读取和 `create` 均不得进行 I/O。
2. 查看 `runtime.order` 和 `runtime.diagnostics` 检查依赖图。必选能力必须有唯一兼容提供者，且其作用域与消费者相同或更长。强依赖环和被阻塞的下游分别报告。可选依赖缺失、成环或启动失败时，`Inputs.optional` 返回空值。
3. 宿主按生命周期持有 `runtime.app`、`app.child()` 创建的账号句柄及 `account.child()` 创建的实例句柄。调用 `handle.service(id, offer)` 会按需启动依赖。`create` 期间读取输入并把接口传给构造器，`start` 期间逐一绑定输出。页面仅接收所需接口，不保存运行时或输入输出容器。
4. `handle.stop(id)` 同时停止受影响的消费者。启动失败后可先停止再显式重试。`runtime.setEnabled(id, false)` 重新解析全局依赖。退出作用域时调用 `handle.close()` 并丢弃旧引用。`stop` 需幂等，启动和释放均要配合协程取消。清理超时或抛出异常后，同一作用域内的该模块保持 `QUARANTINED`，不得复用。

运行 `./gradlew :platform:api:jar :platform:runtime:test` 可独立验证。参见[依赖解析与会话测试](../platform/runtime/src/test/kotlin/com/sh1roko/sdjupocket/platform/runtime)，其中的内存实现覆盖必选读取和可选展示两种消费方式。

## 3. 模块开发入口

### 校园登录与应用锁

- `LoginViewModel` 通过 `AuthRepository.login` 发起登录。`SessionManager.authenticate` 用独立的 Cookie 容器完成 CAS 换票与用户查询，登录尝试限时 60 秒。只有仍属于本次尝试的成功结果才能替换正式会话。`SessionStore` 保存门户会话和身份，`CredentialStore` 使用 Android Keystore 保护供续期使用的凭据。
- 校园登录后，只有校园卡数据或宿舍用电数据在本次登录前后持续启用，`SessionManager` 才预热 epay。教务课表的票据按在线刷新需求获取。`Renewals` 按登录代次和 `MPORTAL`、`JWGL`、`EPAY` 三个域分别共享进行中的续期。请求遇到认证失效时根据发起时的续期序号决定是否再次续期，业务请求最多重试一次。`JwglSession` 管理课表的 idToken，考试与成绩、培养方案仍使用 `JwglWeb` 独立的网页会话。未标记账号的旧教务和 epay 票据需重新获取。
- `AuthRepository.logout` 先标记小程序会话待清理，撤销账号代次、取消旧任务，再逐项清除各域凭据、默认 WebView Cookie、菜鸟隔离资料及导入运行时会话。退出期间移除登录页面树并释放对应 ViewModel。单项清理失败时保留其余步骤，账号绑定的业务缓存留在本机。
- `SdjupocketTheme` 解析明暗模式、壁纸与卡片偏好，向 `PocketTheme` 传入位图、主题色、`CardStyle`、`BarStyle` 和手势选项。共享组件仍在 `ui.component`、`ui.theme` 和 `ui.util` 包中。独立页面可直接使用 `PocketTheme(isDark = false)`，不需要初始化应用。桌面小组件继续独立配色。
- `AppLockGate`、`SettingsStore`、`ui/component/lock/` 和 `ui/screen/security/` 负责 PIN 和生物识别。应用锁保护本机界面，校园和学习通的会话有各自独立的生命周期。

#### 账号写入与进程归属

`SessionStore.accounts` 是主进程内的写入边界。发起异步操作前捕获 `generation`，网络和解析在锁外执行，最终写入使用 `accounts.commit(generation) { … }`。同一账号退出再登录会获得新代次。需要跨页面共享的任务通过 `accounts.scope(generation)` 创建。切换时先撤销旧代次的提交资格，释放锁后再取消旧任务。不要在提交区内发起网络请求、挂起等待或回调页面。

| 入口 | 归属与限制 |
| --- | --- |
| 页面、微件、后台作业 | 同一主进程。微件仅读取 SQLite 和旧版课表缓存，发布前复核账号、房间和应用锁。续期作业只调用 `ElectricityTokenRenewal`，与前台共用续期互斥锁。 |
| 电费广播与 ContentProvider | 接收端位于主进程，提交使用接收时捕获的电费凭据代次。数据库事务与账号写入检查由主进程负责。 |
| 导入运行时服务 | 在清单指定的独立进程内执行。通过既有服务接口返回结果，主进程核对归属后提交。进程内的账号锁不跨进程生效。 |

回归见 [AccountLifetimeTest](../app/src/test/java/com/sh1roko/sdjupocket/data/session/AccountLifetimeTest.kt)。真机复核应使用测试账号和隔离数据，覆盖同账号重新登录、无网络退出、微件锁定及后台作业。

### 概览、课表与达达码

- `OverviewLayout` 保留旧版布局的读取与备份兼容性。每个校园账号首次进入时由 `WorkspaceState.migrate` 生成默认方案，之后由本账号工作区维护其顺序和实例参数。编辑仅修改草稿，点保存后写入。全部隐藏时仍提供进入设置的入口。
- `OverviewScreen` 只为已启用的卡片触发刷新。平板上仅在用电和校园卡相邻时并排，保留用户排序。时钟按本机时间显示，教学周遵循课表的 `Semester`，考试摘要按校历时区比较。考试与培养方案通过 [AcademicBindings](../app/src/main/java/com/sh1roko/sdjupocket/modules/AcademicBindings.kt) 绑定 `SummaryContent`。同类卡只绑定一次栏目，每个实例独立传递展示选项。固定和悬浮顶栏使用同一组刷新操作，点击时重新核对账号、工作区、启用状态和插件权限。没有教务卡或授权投影时，概览不创建教务模型。概览不会查询成绩单。
- 菜鸟卡片进入可见区域并在前台停留 450 毫秒后才会创建待取列表的短时 WebView。与驿站详情共享按淘宝关联隔离的件数。成功结果最多复用 3 分钟，失败提示保留 30 秒。重复卡片和多个窗口只领取一次概览查询。概览不请求身份码，不保留运单或取件信息。界面离开或应用暂停时释放查询页面。
- `OverviewViewModel` 只负责问候区的校园账号信息。[BalanceBindings](../app/src/main/java/com/sh1roko/sdjupocket/modules/BalanceBindings.kt) 为用电和校园卡分别取得数据模块的 `ElectricitySummaryViewModel` 和 `CardSummaryViewModel`。同一窗口重复放置同类卡片时，共享读取和手动刷新，每份卡片单独使用自己的显示选项。关闭详情页后继续显示摘要，去掉跳转和箭头。作业卡与学习页共用 `StudyViewModel` 的待交列表和截止判定。
- [课表模块登记](../features/schedule/src/main/kotlin/com/sh1roko/sdjupocket/features/schedule/ScheduleRegistration.kt) 集中声明共享读者、概览卡、三种小组件、周视图标签和二级入口。[ScheduleBindings](../app/src/main/java/com/sh1roko/sdjupocket/modules/ScheduleBindings.kt) 按窗口绑定内容。`ScheduleOverviewViewModel` 负责合并日期、观察本地变更并按学期刷新，`ScheduleViewModel` 只在课表页面及其子页使用。同类课程卡保留各自的日期和显示选项。确认调用方仍在前台且工作区有效后才发起刷新，已启动的请求可交给周课表继续等待。
- 教务课表由 `SdjuScheduleSource` 选择月份，宿主经 `JwglClient` 完成认证请求，`SdjuScheduleFormat` 将学校响应转换成学期索引，按学校、账号和学期先读内存或 SQLite 再更新网络数据。[课表服务](FOUNDATION.md#课表的来源服务和使用者)统一管理读取。`:app` 负责教务异常、`ScheduleRuleCodec`、缓存、备份和界面。`:contracts:schedule` 定义学校查询和离线格式接口，按日期展开课程并应用显示规则。表头、日历、课程目录与规则使用同一个学期实例。按周渲染仍限于当前周及其相邻周，无课日也保留整列。
- 学校选择由 `ServiceLocator.schools` 统一持有。`schools.project { it.schedule }` 和 `schools.project { it.notices }` 只提供各自的适配器。`ScheduleSessions` 按学校访问期和登录代次复用仓库，按课程数据模块启用周期创建读者。只有课程视图当前仍有效的 `Editor` 能改来源、规则及上次浏览的学期。
- 多窗口恢复可能同时改变学校原始课表和手动、ICS 或表格 选择。`readTerm` 比较读取前后的学期修订，发现变化时重读该学期。取消应直接传递。写入时依次校验账号、模块、学校和数据库，网络访问与解析安排在锁外。重新选择同一所学校后不得复用之前已失效的请求。
- 切换课表先从 `ScheduleHost.Editor.inventory` 获取当前学期的版本。文件选择器只交付临时读取权限。`ScheduleViewModel.previewIcs` 在后台限长读取并调用 `IcsImport.parse`，直到确认才提交。新增来源时同步检查来源页、学期缓存、规则编辑器、概览、小组件、提醒和插件。使用模拟数据覆盖重复课、同格冲突、损坏文件、切换账号、旧页面迟到写入、重复恢复和跨学期边界。
- 模块暂时沿用学校的五个时段和学期推算。`AcademicTerm.current` 将 9 月至次年 1 月划为第一学期，2 至 8 月为第二学期，查询月份分别为 11 月和次年 5 月。`Semester.Legacy` 仅为旧数据等场景提供 2026-09-14 起的 18 周默认值。实际学期按返回日期和 `weekIndex` 反推第一个周一，保留没有课程的教学周。调整校历策略时须同时复核缓存学期键和按首周周一归属的规则 ID。
- 教学日历右上角以短名称显示所选学期。菜单按时间倒序展示本学年两个学期及当前学校与账号在 `course_cache` 中保存的往年学期，只查询学期键，不预加载历史课表。学期偏好按学校与账号保存，原校沿用旧键，兼容旧版仅保存学期编号的偏好。`ScheduleViewModel` 在切换时取消旧任务，只有最近一次有效的主动选择加载成功或命中缓存才更新偏好。窗口单独保存正在浏览的学期，系统重建后先恢复该学期再打开规则草稿或来源页，另一窗口的选择不会覆盖当前编辑目标。账号和实际学期共同限定偏好有效期。概览按当天所在学期加载，不读取课表页预览偏好。备份继续按账号导出所有学期课程缓存及规则，恢复时保留每个学期较新的数据。
- 从课程卡、提醒或桌面组件跳转时传递目标日期，解锁或恢复窗口后仍按该日期查找学期。旧缓存周数不足或新学期起点改变时，用新课表重新定位。用户主动翻页或选择教学周则取消自动定位。
- 备份恢复后，每个窗口的概览和周课表分别优先读取本地版本。初次读取完成的依据是本地课程和对应规则均已就绪。缓存读取被取消、规则迟到或损坏时，保留这次本地优先的机会。课表和规则同时变化时，须等对应版本的规则返回才显示教务课程。手动、ICS 与表格 保持自己的规则。规则页在加载和重试期间保留当前编辑草稿，重新核对学期、来源和原始规则后才允许保存。页面恢复后不能复用上一个启用周期的写入权。
- 教务接口按代表月份返回可能横跨两个学期的数据。整学期的原始响应保留在 SQLite，`ScheduleIndex` 在仓库线程按日期建立索引并共享重复课程信息。概览按日期展开今天和明天，课表只为当前周和前后各一周创建网格。切周不会访问网络或数据库，首尾周只准备真实存在的相邻页。
- 点击课表顶部周次打开教学日历。日历按月展示学期内的教学周，只计算日期，不展开课程。跨月的同一周在两个月份均可选，整行对应同一个课表页。重新进入日历时滚动到所选周所在月份；选中后直接定位目标周，普通返回保留原周次。仅在今天属于本学期时显示「回到本周」。
- 从底栏进入课表时，`LocalTabSettled` 标识标签转场是否完成。转场内优先绘制可见周，转场结束后再分帧准备相邻两周。若用户立即横滑或从日历跳转，目标周直接参与布局，预取范围仍限三周。
- 普通拖动和松手后的惯性滑动共用原来的三周，`isScrollInProgress` 变为 false 后再补齐相邻页。连续跨页时优先覆盖屏幕上可见的两周。回归时检查反向拖回、快速连续切换、周次按钮、跨多周回到本周、学期首尾、跨年、连堂和刷新后的内容。
- 开启卡片模糊时，`ScheduleBackdrop` 在整个视口复用一层模糊壁纸。高斯模糊和毛玻璃由 `CourseBlur` 按周裁剪到有课的区域。液态玻璃只为有课的单元格单独折射，沿用同一张模糊底图。修改行列尺寸、间距或圆角时同步检查遮罩。用高对比度壁纸核对空格、跨节次和左右滑动中的背景位置。
- `official.card.payment` 控制付款码、消费提示和样式编辑，依赖 `official.card`，可与校园卡详情页分别开关。`DadaRepository` 优先使用电机一卡通已核对的授权，失败时使用门户会话读取付款码。`DadaViewModel` 管理轮询与失效，`DadaCodeScreen` 在可见且已恢复时启用屏幕常亮与亮度增强。付款码由宿主独立管理。停用达达码后应停止轮询、清空旧码并归还屏幕策略，保留已经保存的样式。

### 桌面小组件

- `WidgetKind.options` 按类型分组，桌面和预览共用 `RemoteViews`。调整内容后通知桌面重绘，独立于概览同名卡片。新增选项时保留稳定的存储 ID，补充复用视图时的可见性、空态和无障碍描述，隐藏的内容不要留在描述中。

- 注册入口为清单中的四个 `CampusWidget` 子类，尺寸声明见 `res/xml/widget_*.xml`。`WidgetKind` 负责生成 `RemoteViews`，`WidgetGalleryScreen` 用固定示例数据复用同一渲染路径。修改布局后同时核对系统选择器的静态预览。
- `WidgetAppearance` 在 `SettingsStore` 中独立保存，切换后触发缓存失效。Android 12 起，`WidgetPalette` 通过资源 ID 让桌面解析系统 Monet 色板，不依赖应用主题。更改配色时同步检查浅色和深色，关闭时清除桌面复用视图上的背景着色。
- `CampusDataChanges` 只传递失效信号。接入新的缓存写入点时，在保存成功后触发更新。`WidgetUpdates` 合并短时间内的写入，为已放置的小组件共享一份快照，按当前账号、房间和应用锁状态检查可见性。禁止在桌面刷新时主动登录或请求网络。
- `WidgetAgenda` 和 `WidgetPower` 只处理数据，边界测试见 `WidgetDataTest`。上下课及午夜使用非唤醒闹钟，系统延迟投递时按实际时间重算。点按只传递组件类型，统一由 `MainActivity` 在应用锁和登录门禁后导航。

### 座位预约

- 「更多 → 学校事务 → 座位预约」通过 `ServiceLocator.seatClient()` 获取当前页面的 `SeatClient`。`SeatHost` 为同一校园账号和数据模块启用周期内的窗口共享读取服务。`SeatSession` 使用统一认证并核对校园账号，查询令牌只留在内存中。切换日期、场地或账号时取消过期查询。
- `SeatQueries` 根据上海日期和学校返回的可选项确定查询范围，`SdjuSeatSource` 负责学校的请求字段和响应转换。`space/pcTopFor`、`space/pick` 和 `Space/map` 提供开放日期、区域及固定时段，`Space/seat` 查询可选座位。研讨室由 `seminar/siftdate`、`index`、`list` 和 `seminar` 提供日期、场馆、分页列表和人数、开放时间等限制。按接口日期查询，不推断未来天数，时间轴按自午夜起的分钟数读取。
- 当前预约取自 `index/subscribe`，只列座位和空间。历史和违约分别请求 `member/seat`、`member/seatRenege` 及 `seminar/books`、`seminar/reneges`。预约数据实时变化，不落盘、不进备份。错误与空结果分开处理。
- 「学校预约表单」默认开启，依赖预约页面。关闭后只提供查询，页面不再进入预约、取消或浏览器备用入口。每次打开表单都重新授权，`SeatForm` 使用独立的一次性 WebView 配置文件。学校 H5 完成认证、到达首页后仅跳转一次，座位表单传区域、日期和可用座位编号，研讨室传场地和日期。学校最终时段、同行人、签到、预约或取消确认均由学校表单处理。不要以进入表单或关闭页面作为预约成功的依据。关闭后重新查询，失败时可用系统浏览器进入无凭据的学校链接。回归测试只读至确认页，不自动提交。

### 资讯通知

- 「更多 → 学校事务 → 资讯通知」按学校、校园账号和栏目读取 `notice_lists`，上海电机学院沿用原键和加密格式。标题、日期、地址、来源及分页信息留在设备上，正文按需读取，资讯缓存不写入账号备份。刷新失败保留现有标题。资讯、地图和预约在创建 OkHttp 客户端时加上 `handleNetworkDenial()`，让系统拒绝域名解析引起的权限异常通过正常的失败回调返回。资讯页会提示检查网络权限。每栏目上限由 `NoticeIndexStore.MAX_ITEMS` 定义，追加后超过 500 条时沿用最后一次完整保存的分页及其游标。只有当前窗口保留额外内容。旧窗口遇到 `NoticeListChanged` 时重新取快照。
- 校务公告与一周安排的列表只用匿名请求，校验最终地址和对应栏目，解析 `.col_news_list .news_list`。校内通知使用单独的内存会话。`SdjuCampusNotices` 读取学生门户的 `site` 配置，查询站点 2、栏目 50，每页 8 条，从第 0 页开始。接受直接 JSON 和约定的 JSONP 回调，仅解析数据部分。缺少必需字段、重复键、异常总数或会话失效不能当成空列表。联调只记录数量和结构。
- `NoticeParser` 仅将登记过的图片和外链交给阅读器。WebView 禁用脚本与文件访问，外链需用户主动点击。图片限 8 MiB，PDF 限 16 MiB，通过临时文件渲染后立即清理，最多预览 12 页且受图像预算限制。系统网页组件不可用或渲染进程退出时改用简版文字和预览图。简版不加载网页图片或打开行内链接，完整内容从右上角「原文」进入。

### 教务考试、成绩与培养方案

- 「更多 → 学校事务」的考试与成绩、培养方案与内置教务卡共用同一窗口、学校访问、账号和启用周期下的 `AcademicViewModel`。详细调用顺序见[教务查询](FOUNDATION.md#教务查询)。考试、成绩、培养方案分别按需加载，保留各自的加载、错误、上次结果和更新时间。切换学校、切换校园账号或重建会话后，旧窗口不能取用新读者。底栏学习通内容继续由 `StudyViewModel` 管理。
- `AcademicService` 按栏目合并并发刷新，缓存读取和在线查询使用独立接口。`AcademicLocalStore` 只负责本机快照。在线时 `SdjuAcademicSource` 串行访问同一账号的 `JwglWeb`，在 IO 线程完成网络与解析。仅读缓存时不会构造 `JwglWeb` 或访问凭据。请求前后校验学校访问、登录名和会话代次。仅已建立的会话过期才自动重试一次。异常、日志和测试不得包含真实个人数据，缓存与备份只保存解析后的教务字段，不保存原始页面、票据或带内部编号的 URL。
- `AcademicSection` 将考试、学期目录、每个学期的已公布成绩和培养方案分别编码到 SQLite。按学校、校园账号和类别读取，缓存不等待网络互斥锁。成绩先读目录，再在同一个数据库锁内按编号取出列出的学期。目录外的历史不参与页面加载。页面首次打开先读本地再后台刷新，60 秒内重复打开已成功加载的栏目不自动重发请求。网络失败仍显示上次数据，存储失败仍展示在线结果。学期目录和成功学期在同一事务写入，失败学期沿用旧采集时间。单个学期记录损坏不影响其他学期。若某学期的采集时间晚于目录，需提示两者并非同次更新。恢复备份按学校、账号和栏目更新版本，从点击到等待服务、读盘、联网和写入都保持原栏目的版本。导入窗口保留教务模型，可见栏目收到恢复通知后只重读本地，已读过的屏外栏目在下一次显示时补读。旧响应无法写回恢复后的栏目。
- `AcademicRecords` 按表头解析考试，按学期提取明确公布的成绩。学期编号只用于匹配本学期数据。单个学期读取失败时允许继续展示该学期上次的记录，接口明确返回空列表时不回填。重修辅助信息缺失时仍显示已公布成绩。
- `PlanParser` 只读取内联数据，不执行网页脚本。按照 `moduleList → children → courseList` 展开，避免重复读取汇总用的 `allCourseList`，进度由服务端给出的学分计算，保留超额完成的原始数值。搜索仅过滤列表，不改变学分总数。协议详见 [教务 Web 通道](API-NOTES.md#31-教务-web-通道)。
- 回归时核对已结束考试折叠、同名重修、未公布成绩、零分、空值、部分学期失败和计划外课程。用长课程名、多层模块、超额学分、替代认定及空方案样例检查窄屏展示，网络测试仅查看结构与通过状态。

### 学习通

- [数据服务与页面](FOUNDATION.md#页面与数据的独立开关)可分开停用。停用学习页后，作业卡不再提供跳转。作业卡、提醒及授权插件继续依赖数据模块。插件单独发起的同步必须持续核对权限，原生页面的主动刷新独立判断。
- 从学习页或登录信息进入同一个 `StudyAccountScreen`。账号密码使用非持久化输入状态。手动网页登录沿用默认 WebView 配置。多个窗口共享一个网页登录入口，旧页面释放并完成 Cookie 清理后才能由其他窗口接手。两个入口都打开 `StudyLoginPage` 的标准表单，只有指定的 HTTPS 路径可以提交或触发回站验证。窄屏另测账号密码、短信验证码和二维码滚动区域。
- 密码登录由 `StudyLogin` 选择隔离方式。优先使用命名 WebView 配置，否则由未导出的 `:studyLogin` 进程在加载 WebView 前配置 `study_login` 数据目录。禁止在主进程默认配置上尝试密码登录。两种方式均不可用时保留手动网页登录。独立进程不初始化业务服务，目录不参与系统备份和迁移。
- 两条路径共用 `StudyForm`，串行清理 Cookie、加载官方 HTTPS 登录页、检查地址与表单，再通过限定来源的消息端口一次性填写，调用官网按钮。表单 25 秒超时，跨进程等待上限为 32 秒。应用私有 IPC 在表单就绪后复核登录归属，仅传递当次输入和结果，不放入 Intent。成功、取消和异常都会销毁页面。不要记录账号、密码、回跳地址或 Cookie。
- `StudyViewModel` 用课程目录验证候选会话，通过 `StudyAccountAccess` 校验归属后提交给 `SessionStore`。只保存验证过的会话快照。两者分开使用 Android Keystore，附加认证数据为校园登录名。退出、换号时清除并拒绝旧请求写回。网页登录成功会移除保存的密码，避免凭据与新账号不一致。
- `StudyService` 通过 `loadStudyBatch` 合并三个读接口的失效信号，作业与考试分批展示，先到的列表无需等待另一项。已有会话先读取，仅明确失效才重登一次并重读。刚恢复账号密码时先登录再读取，同轮不再重试。验证码、密码错误、重复失效会暂停自动提交。部分接口仍失效时保留另一列表。普通网络和解析错误不触发重登。重新绑定学习通账号或导入其凭据后，即使校园账号不变，也要丢弃上一次绑定的结果。
- `ChaoxingStudyRequests` 选择课程目录、作业和考试入口，宿主 `StudyWebClient` 限定 HTTPS 主机及重定向。课程目录用来补齐列表中的课程名。作业或考试解析失败可以与另一部分独立显示。
- `:adapters:chaoxing` 中的 `StudyWebParser` 识别作业的状态、真实截止时间及可用的倒计时。倒计时推算的日期标注「预计截止」。已提交、已截止、缺少截止与倒计时的条目从待交视图剔除。考试读取网页已有的标题、课程、时间和状态。
- 列表当前只保留在登录周期内的内存状态。已连接账号启动后仍需重新读取列表，网络失败时可保留本次进程内上一次成功结果。底部按钮优先启动学习通 Android 应用，失败时尝试打开官方网页版。

### 菜鸟驿站与淘宝账号

- `official.station.view` 提供驿站详情、添加包裹与跳转入口。`official.station` 提供待取摘要和概览卡。模块设置和淘宝关联分别管理。添加成功或结果未确认会使其他可见窗口的列表失效。普通刷新不触发跨窗口重复读取。
- 「更多 → 生活服务 → 菜鸟驿站」和「更多 → 登录信息 → 淘宝账号」通过同一个 `TaobaoAccountScreen` 管理会话。参考 HandyCode 的 [网页入口](https://github.com/xianhe51920/handycode/blob/303897d43b6fa410f9a494afd1357b11b7f03bdf/app/src/main/java/com/fairycrane/handycode/UrlPolicy.java) 和 [身份码及包裹的读取方式](https://github.com/xianhe51920/handycode/blob/303897d43b6fa410f9a494afd1357b11b7f03bdf/app/src/main/assets/taobao.html)。本项目自行解析字段，由 Compose 和 Miuix 显示身份码、列表、运单号输入框与查询结果。
- `StationProfiles` 使用 AndroidX WebKit 的 [多配置接口](https://developer.android.com/reference/androidx/webkit/WebViewCompat) 隔离淘宝与学习通。缺少 `MULTI_PROFILE` 时提示升级系统 WebView。新登录创建随机的 `pickup-` 配置，淘宝会话由 WebView 管理。登录页面不注入脚本。登录回跳或手动验证后，只有成功读取身份码才能关联。校园会话保存配置名和关联状态，取消、退出、失效或切换校园账号时解除关联并清理该配置；退出校园账号清除全部 `pickup-` 配置。WebView 仍持有的旧配置会延后重试，并在后续加载时再次尝试删除。
- 隐私页面通过 `SecureWindow()` 声明保护范围。`ScreenshotHost` 统一管理当前窗口，默认在最后一个受保护页面退出后才释放由应用添加的 `FLAG_SECURE`。关闭保护后仅在 Android 14 及以上、隐私页可见时监听系统截屏事件。系统不会把图片交给回调，ADB 截图不能用于验证提醒。身份码和列表保存在页面内存，退出或切到后台后重新获取。系统备份规则排除 `app_webview` 和会话偏好，手动导出也不包含淘宝会话和包裹数据。调试时请使用虚构数据，避免记录网页、运单、条码或登录凭据。
- `:adapters:taobao` 中的 `StationPage` 校验 HTTPS 来源和路径。`StationDocument` 在短生命周期 WebView 中加载对应页面，通过 [station.js](../app/src/main/assets/station.js) 读取指定字段。结束后销毁 WebView。仅在前台采样。身份码页面确认登录失效时可解除当前关联。待取页含有跨域框架，单独遇到登录跳转时提示核对账号并允许重试，保留已有的淘宝关联。系统 WebView 不可用、超时、未知结构与明确空列表分开处理。

| 页面 | 解析与刷新 |
| --- | --- |
| `identity-code` | 仅接受已加载的内嵌 PNG 条码，解码前限制大小和尺寸。前台展示 150 秒后重新获取，可手动刷新 |
| `m-end-school-tab/home` | 在同源框架中打开「待取件」，读取站点、包裹标题、快递描述。兼容新旧包裹卡片，以及无包裹、单个或多个手机号均未查到的提示。待取总数与当前已解析的行数不匹配时继续等待，最多展示前 100 件 |
| `school-search-ssr` 或 `school-search` | 用户点「搜索并添加」后填写运单号，核对页面显示的号码后提交一次。收件人核验交给用户完成。已添加、未到站、未查到和提交后超时应分别处理；提交后登录失效或解析失败同样按结果不明提示返回刷新。首次提交等待期间忽略返回，进入收件人核验后可返回 |

真机上发现淘宝首页有时只显示菜单，待取区域停留在加载占位。若页面就绪后连续五次采样仍未得到结果，`station.js` 通过该页自带的 `lib.mtop` 发起一次 `queryMultiStaPackages4Xy` 只读查询。由淘宝客户端库携带同一 WebView 的会话，应用不复制 Cookie。仅解析成功响应中的待取分组，按页面的第一、三行展示，省略收件人行。空结果需要同时满足待取数量为零和存在 `noPackage` 标志。查询失败或结构不明时继续等待页面，不用超时推断空列表。

运行 `node --test tools/station/projection.test.mjs` 用模拟 DOM 验证 `station.js` 的解析分支与提取规则（不校验真实页面选择器），`StationPageTest` 验证入口和运单号限制。MEIZU 20（Android 16，WebView 158.0.8127.92）使用无联网权限的独立测试包和模拟页面验证了登录、退出、身份码、站点和柜机列表、空列表、登录失效、页面结构变化、添加与收件人核验、提交超时后返回刷新。另用同机已登录的真实淘宝账号验证身份码显示、待取空列表、手动刷新及离开后重进。用户补充实测确认有待取件时取件码显示正确，身份码可用。手动添加运单仍待真实场景验证。

### 校园卡与宿舍用电

- `ServiceLocator.card` 按校园登录和校园卡数据模块启用周期提供 `CardService`。概览和详情可合并同时发起的在线同步，分别读取轻量统计和详细账单。`CardRepository` 实现 `CardLedger`，通过 `EpayCardDataSource` 将经 aTrust 认证的余额和流水查询交给 `SdjuCardSource`。每次在线同步先查余额，第一页流水满页时再查第二页。流水请求失败时保留余额，标记近期流水待重试。成功返回空列表可以清除这一提示。
- 历史流水由 `CardHistoryBackfill` 在后台逐页补全，全部保存在 `card_tx`，消费统计以本机保存的全部流水为准。概览用 `EXISTS` 判断是否有流水，按账号和时间索引从本周一与本月一日中较早的一天查到今天结束，一次汇总今日、本周和本月消费，排除充值。概览不统计全部笔数或商户排行。流水列表按本周、上周、本月、上月、全部切换（`CardRange`），条数多时分批显示。
- 流水按时间倒序分页。每页入库后记录下一页，旧版缺少页码的进度会重新核对。若前两页全是新交易，旧流水前面可能存在缺口，从第三页继续补录。短页表示结束，连续返回同一整页时暂停并保留重试位置。
- 概览和详情通过 `ElectricityRepository` 按账号、当前房间与房间修订号管理查询和写入。内置 `ElectricityService` 优先使用可用的电表会话，查询失败时回落 epay。没有电表会话时，强制刷新、优先联网或缺少缓存才访问备用来源。两者都失败时保留当前房间缓存。微信查看为独立回落入口。
- 小组件和低电量提醒通过 `ServiceLocator.electricity` 读本地快照。关闭宿舍用电页面不影响这些读取。关闭用电数据会暂停小组件内容、低电量提醒和用电后台续期，不清除微信小程序授权。达达码仍可按自身的启用状态请求前台续期。
- 用电首屏查询最近三个月，`ElecHistoryBackfill` 使用同次查询核验的房间和凭据，逐月向前补到 2026 年 9 月。空列表表示空月，缺失列表或请求失败时保留断点。换房、退出或取消任务后，未写入的月份留到下次重试。趋势图按 14 天、8 周或 6 个月显示，余额曲线按校园时区的自然日筛选，缺失日期不会用更早的读数补足。
- `RuntimeApkImporter` 和 `ElectricityRuntime` 界定用户自备组件的导入与生命周期。`ElectricityLoginViewModel` 管理扫码、等待、取消和清除会话，取得电费凭据后通过校园账号核对再关联。配置页与查询页分开，退出用电登录与移除运行时是两个操作。
- WeAppDev 2.4.0（`STABLE_240`，versionCode 240）的 Rust bridge 新增登录渠道接口；`RustCore` 同时声明 1.1.0、2.0.2 与 2.4.0 的 native 方法并集（81 个，2.4.0 实际注册 79 个）。导入成功时在 staging 目录写入 `identity`，后续运行时进程据此选择桥接路径；旧导入没有该标记，仍走 2.0.2 的旧入口。2.4.0 初始化前会调用账号迁移入口，并使用会话目录内的 `weappdev_accounts.db` 保存账号、渠道与续期配置。旧安装沿用 `electricity-runtime-session`。新导入按 `runtime-v2-<uuid>/session` 隔离，候选包校验成功且工作进程已退出后才替换活动标记并清除旧授权。重新导入成功后需重新扫码。
- 2.4.0 登录通过 `wmpf_login_channels` 的 `default_channel` 和 `channels` 选择一个已启用且可用的渠道（默认渠道优先，支持自动续期的优先），逐个用渠道专用入口生成二维码；渠道不可用时自动尝试下一个。自动续期请求 code 失败时调用当前账号的 native 重登，native 会按账号保存的渠道和 `all_switch_channel_on_fail`／`all_switch_channel` 配置尝试其他已启用渠道，成功后重试取码一次。刚完成扫码确认的取码不触发重登。后台任务和前台续期统一在主进程调用 `ElectricityTokenRenewal.renewToken`，只有原生操作通过 IPC 交给 `RuntimeService`。续期使用当前校园账号绑定凭据的到期时间，退出或清除授权后丢弃在途结果。
- M12 已在 Android 15 模拟器完成导入、扫码、查电量和冷启动刷新。用户也在 MEIZU 20（Android 16、arm64）验证了运行时导入和电量查询。普通 Release 包通过构建，Release 页内登录、升级回滚、双账号和双房间并发、真实历史流水对照与 24／48／72 小时会话状态仍待补测。2026-12-24 以 MEIZU 20 独立探针验证 WeAppDev 2.4.0 的 gate 解密、旧账号库迁移与新初始化、pcmgr 和 qbbrowser 的渠道二维码；用户随后在主应用中完成了 2.4.0 真机导入和扫码登录验证。跨渠道续登及长时间后台续期仍待验证。详情见 [M12 实施与审阅记录](M12-REVIEW.md)。

### 同账号备份与合并

- `BackupScreen` 位于更多页的「账号与应用」。使用系统创建、打开文档的选择器，只访问用户指定的文件。密码仅保留在当前页面和本次任务中，进程重建后需重新输入。文件名不含姓名、学号。
- `BackupRepository` 在进入页面时记录学校访问、校园登录名和登录代次，文件选择结果也受此限制。导出只读取相应归属的记录，失败时尝试清除未完成文件。导入先验证加密文件和归属，再处理附件。`BackupMerge` 在锁外预检课表与规则。合并时使用本机账号主键，提交前再次核对会话与学校。恢复只失效被修改的学期与相应规则，离开备份页会取消尚未完成的任务。
- 含表格数据的备份使用 v20。外层长度受限，认证后首字节标记 v4 至 v19 的基础布局，学校与账号检查通过再读带长度的本地考试层，其余字段按基础布局解析。表格课表仍在对应学期本地来源中。导入前验证枚举、大小和格式。库中已有考试按规范化名称、日期和开始时间保留，新增记录与其余数据同事务提交，成功后再更新独立修订。无账号模式不进入此路径。
- 备份 v1 至 v12、v15 至 v19 归属上海电机学院，原校仍按所选内容写入最低适用版本。其他学校用 v13 保存学校标识、登录名、课表和规则。包含教务记录时使用 v14，在上述字段后追加教务区，可只备份教务。学校标识写入加密内容。两个版本均禁止加入其他业务、设置、凭据和图片。手动、ICS 与表格 来源由宿主解码，学校快照用该校的 `SchoolScheduleFormat` 校验。新增适配器时，先验证其他学校的同名账号和旧文件都不能写入。
- `BackupCodec` 的 v4 文件以 `SDJUPKT` 和单字节版本开头，后续为随机盐、随机 IV 与带认证标签的密文。使用 PBKDF2-HMAC-SHA256（60 万次，16 字节盐）派生 AES-256 密钥，GCM 使用 12 字节 IV 和 128 位标签。文件头作为附加认证数据。记录部分上限 16 MiB、10 万行、128 个学期，单份课表上限 1 MiB。v4 在 v3 末尾按白名单追加可选的概览和外观设置，不包含 PIN、生物识别或壁纸图像。旧版文件没有个性化配置时保留本机设置。v3 在 v2 数据后追加教务缓存行（类型、毫秒采集时间、长度和二进制内容，单行最大 1 MiB），导入时校验版本、结构、层级和键唯一性。v2 的末尾是字段数量（0 或 2），选中时依次写入学习通账号和密码。解码时用文件的实际版本验证认证标签。v1 末尾的四个 Cookie 字段只校验格式并丢弃。格式调整须增加版本并保留旧文件回归测试。
- 导出个性化设置且调整过小组件内容时使用 v9。在 v8 的标题图标开关之后用 `writeUTF` 写入偏离默认值的 `WidgetOption` ID 列表，拒绝重复或未知 ID。保留 v8 的规则和附件段。旧备份沿用默认内容。
- 桌面小组件仅使用非默认外观且导出个性化设置时写入 v8。在 v4 个性化记录之后写入可空的达达码样式（空字符串表示缺失）、Monet 开关和标题图标开关，再写入 v6 规则与附件段。只迁移偏好，动态色由接收设备决定。
- 未使用 v8 或 v9 时，导出个性化设置且已配置达达码会写入 v7。在 v4 个性化记录之后用 `writeUTF` 写入 `DadaStyle` 字段，其后保留 v6 规则列表（可为空）、壁纸标志和可选附件。自选图标仅保留 96 × 96 的 ARGB 像素，按大端编码后转成 49152 个 Base64 字符，读写时检查长度、枚举和不透明色。旧文件缺少达达码样式时保留本机设置。
- 不含达达码配置但有课表规则时写入 v6，沿用 v5 的记录长度字段。在 v4 记录末尾追加规则数、各规则的字节长度与 `ScheduleRuleCodec` 数据（单条上限 12 KiB），再写入有无壁纸的布尔值。有壁纸时继续读写附件头和附件，无壁纸时检查文件已结束。导入前验证规则范围、标识唯一性和账号，导入时按同一键保留更新时间较新的版本。旧文件缺少规则时保留本机规则。
- 不含达达码配置和规则且有壁纸时写入 v5，版本字节后额外写入 4 字节大端记录长度（含魔数和版本，不含长度字段）。记录密文中追加随机 32 字节附件密钥、两张图的字节数及可选主题色。`WallpaperAttachment` 按裁剪图、可选原图的顺序，以 1 MiB 为一块独立使用 AES-GCM，IV 由文件序号和块序号组成。裁剪图上限 68 MiB，原图上限 64 MiB。即使跳过图片也验证每块和文件结尾。
- 默认只导出裁剪图，原图由用户单独选择。导入时 `WallpaperStore` 在应用私有目录暂存并验证图片，成功后才合并记录并替换壁纸。写入 `ready` 后若中断，下次启动继续提升已校验文件。无图片或跳过恢复时保留本机壁纸。仅恢复裁剪图时，若与本机文件逐字节一致，保留已有原图。
- 教务备份沿用 `AcademicRow.MAX_ROWS` 的 131 行上限。先查询编号、时间和长度。超出条数时优先保留考试、培养方案、目录及其引用的所有已存成绩。剩余名额按采集时间从新到旧分给目录外的历史学期。导出先在数据库锁内读取选中行，随后每批最多读取四条其余历史，在锁外校验内容。批间检查取消、账号及学校变更。导出结果提示只留在本机的学期数，不删除本地记录。无法确定目录、记录损坏或必需项超限时停止导出。验证见 [AcademicArchiveTest](../app/src/test/java/com/sh1roko/sdjupocket/data/backup/AcademicArchiveTest.kt)。
- 写入文件前及合并前均以 `SchoolTimestamps.latest()` 校验教务记录，允许采集时间最多超前一天。超过时拒绝合并。导出时若超前的只有目录外历史，首次尝试仍失败。用户可选择仅本次跳过这些记录。重试时重新检查目录，当前列出的学期、考试、目录、方案和损坏记录均不能跳过。原始记录留在本机，略去数量只用于导出提示。有效备份可修复旧库中异常超前的记录。覆盖格式和异常验证见 [SchoolBackupCodecTest](../app/src/test/java/com/sh1roko/sdjupocket/data/backup/SchoolBackupCodecTest.kt)。
- `BackupDatabase` 在一次 SQLite 事务内合并六张表。教务数据只在同校同账号下按类别和学期保留较新的记录。交易按流水号、余额按日期保留本地记录。用电按房间与日期补齐未知用量或缺失余额，零值有效。课表在同校同账号下按学期比较原始采集时间。房间号只在本地为空且备份中有对应读数时补入。同步进度、校园密码、支付码、用电令牌及运行时不在手动备份内。
- 学习通账号密码备份在两端默认关闭，需分别勾选。只导出本机已保存的账号密码。导入时用当前设备密钥重新加密，已有登录或已存密码均不覆盖。下次同步时联网登录，恢复的凭据不代表已验证的会话。密码和房间设置在 SQLite 提交后应用，若进程在此时中断，可重新导入。

### 外观与导航

- `SettingsStore` / `SettingsViewModel` 管理系统、浅色、深色模式、壁纸不透明度与顶底栏开关。`WallpaperStore` 在本机读取用户选图并处理 EXIF、尺寸和写入失败，使用 `noBackupFilesDir` 中的 `AtomicFile`。
- 冷启动图标和桌面图标共用 `launcher_paths.xml` 的校园卡及口袋轮廓。`launch_motion.xml` 在默认动画倍率下用 440 毫秒完成缩放回弹和卡片落位。Android 12 及以上由系统播放并退场，Android 13 及以上请求 `icon_preferred`。Flyme 上接管系统退场时可能提前露出一帧首屏，请保留系统交接。Android 8 至 11 由 `LaunchMotion` 在首次启动时播放同一矢量动画，动画和首屏都就绪后淡出 80 毫秒。系统动画倍率与首屏准备时间会影响实际时长。
- 回归时分别检查从桌面冷启动、切后台再回来、横竖屏、系统深浅色与关闭动画。启用应用锁时只允许露出解锁页。进入动画期间同步加载壁纸并准备界面，避免固定延时或新建启动 Activity。壁纸加载或启动动画等待设有超时与异常兜底，失败时照常进入界面；Android 8 至 11 的启动覆盖层另有看门狗，动画回调丢失时也会移除。
- 冷启动时，`MainActivity` 在后台读取壁纸和莫奈种子色，等两者就绪后再显示首帧。裁剪时同步更新 `wallpaper_palette`，缓存放在壁纸旁的非备份目录。旧版升级、文件变更或缓存失效时自动重新取色，清除壁纸会一并移除缓存。回归时检查首次升级、再次冷启动、重新裁剪、恢复默认和手动主题色。
- 选图后先进入 `WallpaperCropDialog`：双指缩放、拖动，在与窗口同比例的裁剪框里圈定要用的区域，确认后才解码该区域并设为壁纸（`WallpaperCropGeometry` 只负责几何计算）。原图另存一份，之后可以不重新选图直接「调整区域」；旧版本设置的壁纸没有原图，需要重新选一次。
- `WallpaperSurface` 绘制应用根背景。`BlurredBar` 将不透明的磨砂壁纸与会淡出的页面内容分开采样：滚进栏下的文字先散开，再往屏幕边缘淡出，壁纸仍保留。屏幕边缘镜像取样，避免磨砂层因读到透明像素而漏字。分界线只有一个物理像素，默认配色下随明暗换白线或黑线，自定义主题用主题色。
- `MainScreen` 让顶栏和底栏各自在「模糊」「悬浮」里二选一，两者共用一个液态玻璃开关。悬浮顶栏（`FloatingTopBar`）和悬浮底栏共用 `FloatingBarSurface`，用合并后的壁纸和页面内容采样。不支持运行时着色器的设备使用降级样式。详情页通过 `InkScaffold` 和 `PageContent` 将栏所需的边距放进滚动容器，让文字能滚进墨水层；底部没有主页面的标签。地图仍保留完整可操作的视口，登录页和登录 WebView 不使用墨水层。
- 「外观 → 卡片效果」通过 `CardEffects` 保存每种效果的独立参数。旧版开启模糊时迁移为高斯模糊，仅调低不透明度时迁移为半透明。恢复默认只影响所选效果。高斯模糊未指定不透明度且无法模糊时（Android 13 以下或没有可见壁纸）保持不透明，与旧版一致；其他预设按各自的不透明度降级。首次修改卡片设置时清理旧的模糊偏好键。
- 新增卡片使用 `AppCard`，独立的分段控件用 `cardControlSurface`。内嵌控件复用父卡片的背景，仅加轨道底色。毛玻璃在模糊后绘制颗粒，液态玻璃使用悬浮栏的折射和高光。校验时切换五种效果，在明暗两种配色下检查「学习 → 按紧急度 / 按课程」、校园卡、用电图表和课表。比较颗粒感和折射强度的两个端点，重启后检查每项参数。
- 点按底栏切换标签，水平拖动页面不会切换标签。标题与内容均使用 280 毫秒的水平转场。内容通过 `graphicsLayer` 平移，避免逐帧重新摆放整页。悬浮底栏单独记录手指目标位置，点击和拖动均以触点确定选中页。快速连续点击时确认最后一次选择生效，系统返回预览仍由手势控制。课表仍可横滑切周。达达码只在选中且处于前台时显示二维码及维持高亮。
- 分段切换统一用 `SegmentedTextSwitch`。`LocalCardStyle` 决定平移或液态指示器。液态模式复用 `DampedDragAnimation` 和 `liquidIndicator`，分段控件等待水平滑动超过触摸阈值再接管手势，底栏仍按下即响应。内容过渡使用 `slideBetweenTabs`，离场列表使用 `pageInteraction` 禁止点击。回归时检查连续点按、取消、垂直滚动和手势松开后的目标页。
- 主标签按需创建。概览、学习、课表、更多各保留一份组合。正常切换只测量和放置起点与终点，禁止中间标签参与绘制和点击。达达码退出动画完成后卸载。退出账号和导入备份后重建主页面，避免复用旧数据。新增标签时要确认是否适合保留，并将计时、刷新和设备相关的副作用绑定到可见状态。
- `ScheduleHost` 和 `ScheduleRepository.Source` 绑定登录账号、会话代次与模块启用周期，规则写入后通知课表与概览重读。`ScheduleHost.Editor` 还绑定页面打开时的视图启用周期。提交前核对学期起点、来源版本与规则原值。若另一窗口已修改、删除或恢复同一规则，提示重新打开并保留对方的修改。`ScheduleRules.entriesOn` 只在展示时合并当天的教务课程和自定义课程。按 `Semester.firstMonday` 隔离学期，整门课按原名匹配，单次规则再匹配周次、星期与起始节次。隐藏优先，单次修改只覆盖填写的字段。自定义课程用 UUID 标识，改名或改时段后仍为同一条。重叠时段合并为一个可点击区域，详情保留全部课程。切换学期时应同步调整学期起点和教学周数。
- 学习和课表入场时先量出固定控件的高度，再按可用空间布局列表和网格。课表每列一次绘制空格与课程背景，按节次放置课程文字。相邻周仍在入场完成后分帧准备，切回课表时复用已有周。
- 「更多 → 登录信息」与学习、用电及驿站右上角复用账号组件。子页各自管理返回，切换账号页不应触发用电读数加载。
- 预测性返回默认开启。通过 `NavigationBackHandler` 读取系统进度，上一页的准备与手势采样分开执行。详情页预览上一级，其他主标签预览概览，概览本身交给系统处理。参考 MiuixPredictiveBack 的 56 dp 位移、90% 缩放和 82 dp 轴心边距。无进度事件时保留普通返回。验收时应观察松手前的页面位移，并检查滑回起点后仍停留在原页。
- 左右边缘交给系统，不申请手势排除区。拖动期间只按系统进度绘制，进度不超过 1.5% 时位移为零。超过阈值后将进度重新映射为 0 到 1 的 `p`，用二次减速曲线 `p × (2 - p)` 驱动位移和缩放。停留不会自动推进预览，松手后才播放取消或退出动画。
- 系统确认预测性返回时立即切换目标页，顶栏和底栏同步开始切换。上一页从下一帧起接收输入，退出页只在上层绘制。380 毫秒退场期间点击另一标签、重新打开详情或继续返回，应以新操作为准。取消手势时保持原页及原选中项。若提交返回后目标页未在超时内变化，预览状态自行复位，不会一直拦截返回；横移手势被禁用（提交、切后台或失去返回权限）而没收到取消回调时，同样恢复当前页并恢复输入。
- 在 `MainActivity` 中随明暗主题设置窗口背景。魅族 20（Android 16）冷启动对照测试中，仅保留清单主题背景时，虚拟触摸屏滑动可能只收到开始和结束事件。在窗口挂载后设置背景可恢复连续进度。
- 验收时用 `adb shell dumpsys window` 检查 `mSystemGestureExclusion`。从左右边缘慢拖、停留、回拉取消，再次拖动并松手返回。覆盖双开关同时开启、关闭预测性返回、首次冷启动和明暗切换。分别记录 `adb shell input swipe`、支持时的 Android 虚拟触摸屏（`uinput`）和手指实测结果，普通 ADB 注入可能掩盖缺少进度事件的问题。
- 横移返回默认关闭。参考 [KernelSU 管理器](https://github.com/tiann/KernelSU/blob/main/manager/app/src/main/java/me/weishu/kernelsu/ui/MainActivity.kt) 的选项，使用 `miuix-nav` 的 `navSwipeDismiss` 处理方向、子控件竞争和松手判定。仅最内层详情响应，PIN 流程仍由安全页管理。回归时检查左右边缘、短滑取消、连续两次返回、课表切周和滑块调整。

### 校园地图

- 「更多 → 生活服务 → 校园地图」通过 `ServiceLocator.campusMap` 获取底图与地点。`SdjuMapSource` 处理[学校位置服务](https://gis.sdju.edu.cn/cmipsh5/#/)的公开 GeoJSON 和地点数据。临港、闵行分别对应地图 1、2。先显示所选校区的底图，再预加载另一校区并同步地点。地点层缺失时仍可浏览底图并单独重试。
- `MapQueries` 按校区和图层分别串行读取。已保存的图层在显示期间可跨窗口复用。优先解析旧缓存，文件缺失或损坏时联网补取，解析通过后才写盘。`CampusMapStore` 使用无账号客户端、原子写入与原有 `noBackupFilesDir/campus-maps/` 文件名。地点缓存只记录名称、坐标和图标类别，离线文件不含用户位置。
- 「地图定位」默认开启。`CampusLocationSession` 在可见且恢复的地图页申请前台权限，只在显示位置标记时监听设备方向。位置和朝向仅留在页面内存，暂停、离开或关闭定位时释放监听。关闭定位或拒绝权限仍可查看两个校区。
- 地图按视口裁掉不可见的地物，树木按固定网格随缩放抽样，单次绘制最多 160 棵。定位标记独立绘制，朝向变化无需重绘底图。右下角的定位按钮回到当前标记，定位在另一校区时会先切换校区。

### 达达码与校园卡消费提醒

- `DadaRenderer` 在后台按码点形状和图标选择 M、Q 或 H，四周保留四个模块的静区。渲染后在本地用 ZXing 核对内容和 560 像素缩小图。识别失败时重试标准掩码，再检查黑白码。透明背景的检查基于白底，无法预判真实壁纸和商户设备。预览只能使用示例字符串，付款码不得落盘或传给其他识别服务。
- 优先使用当前账号绑定的电机一卡通授权。`accountinfo` 再次核对学号并读取余额（分转元），随后 `offline` 取付款码。`PaymentCode` 只为这一来源绑定 `queryQrcodeNotify` 查询，禁止将门户码发给该接口。令牌过期时后台尝试续期，当次可先出门户码，下次取码时重新选源。
- 启用提醒时在前台约每秒检查一次 `data.data`。空结果表示等待，`wip` 隐藏付款码，约 10 秒仍未确认则提示核对流水。`success` 和 `failed` 分别显示成功、失败，金额只取通知中明确标注的付款金额。网络异常延长间隔，切换或离开立即取消旧轮询并丢弃迟到结果。
- 无匹配授权或小程序取码失败时走融合门户。此时 `CardReceiptMonitor` 每 5 秒从 epay 流水筛选新消费，按上海时间判断、按交易号去重。流水可能延迟或来自实体卡，不能确认当前码核销。所有来源均禁止通过余额差额推测交易。入账后重读余额，关闭弹窗后换码。
- 网关会话过期可能返回 HTTP 200 且只有验证脚本，`EpayHtmlParser` 抛出会话过期异常，由 `SessionManager.run` 续期并重试一次。在线余额读取失败时只显示当前账号已保存的余额快照和记录日期。

## 4. 持久化与配置边界

[AppDatabase](../app/src/main/java/com/sh1roko/sdjupocket/data/local/db/AppDatabase.kt) 当前为 `sdjupocket.db` v9。v9 在原结构上增加 `exam_tables`，不重写教务数据。v8 将 v5 至 v7 的教务缓存迁入 `sdju`，直接复制账号、记录键、采集时间和原始载荷。更早的数据库直接创建新表。课表、规则和教务使用 [SchoolAccountId](../app/src/main/java/com/sh1roko/sdjupocket/data/local/db/SchoolAccountId.kt) 生成读写条件。

v7 的 [ScheduleTables](../app/src/main/java/com/sh1roko/sdjupocket/data/local/db/ScheduleTables.kt) 在升级事务内重建两张课表相关表的唯一键。升级前的记录写入 `sdju` 名下，保留行号、时间戳和原始内容。复制在 SQLite 内完成，避免大课表经过 `CursorWindow`。若迁移失败，由事务回滚，保留旧库以便重试。数据库版本和手动备份版本分别演进。

v6 新增独立的课表规则表，不改写原始课表。v5 仅新增教务缓存表。v3 升至 v4 无需变更表结构。用电历史的补录和查询起点为 2026 年 9 月 1 日，升级时保留此前已有的本地读数。缓存键与读取条件应同时核对，业务查询只按自身键取数据。

| 表 | 关键字段或唯一键 | 用途 |
| --- | --- | --- |
| `account` | `studentNo` | 将校园账号映射到内部 `accountId` |
| `exam_tables` | `accountId + schoolId` | v9 增加本地考试批次。每个归属至多 32 批、1024 场、1 MiB，按 256 KiB 读取 |
| `academic_cache` | `accountId + schoolId + kind` | 考试、成绩目录、分学期成绩及培养方案，v5 新增，v8 增加学校 |
| `course_cache` | `accountId + schoolId + term` | 学校课表快照或本地来源与采集时间，v2 新增，v7 增加学校 |
| `schedule_rule` | `accountId + schoolId + ruleId` | 课表规则、启用状态和修改时间，v6 新增，v7 增加学校 |
| `elec_reading` | `accountId + roomId + date` | `date` 为抄表日，`balance` 为该日余额，`usage` 为前一日用量（负值表示未知）。旧缓存和备份格式不变，统一在 `dailyElectricityUsage` 中按实际用电日汇总 |
| `card_tx` | `accountId + txId` | 消费、充值等流水防重 |
| `balance_snapshot` | `accountId + date` | 校园卡日余额快照 |

用电与课表的缓存采集时间和当前时间含义不同。`0` 表示服务确实提供了零值，`null` 或缺失值表示该项未知。用电和流水的历史补全进度（是否取完、连续出错次数）保存在 `sdjupocket_history_sync`，按校园账号隔离，用电再按房间隔离；它不参与备份，换机后补全从头再走一遍，重复数据由唯一键吞掉。SQLite 缓存的备份行为以实际 XML 和 Android 平台规则为准，数据库当前没有被规则显式排除。已通过备份规则排除校园和相关服务会话、加密凭据、调试会话日志以及学习通和淘宝使用的 WebView 目录。导入运行时与壁纸位于应用的不备份目录。 [传统备份规则](../app/src/main/res/xml/backup_rules.xml) · [云备份与换机规则](../app/src/main/res/xml/data_extraction_rules.xml)

## 5. 验证和构建产物

```bash
./gradlew :foundationCheck :app:assembleDebug :app:assembleRelease
```

根任务 `:foundationCheck` 在生成任务图时检查项目依赖，在所有 Kotlin/JVM 模块运行 `test`，在 Android 应用与库运行 `testDebugUnitTest` 和 `lintDebug`。可单独运行 `:checkModuleBoundaries` 检查跨模块引用。检查覆盖不同配置的直接项目依赖和通过 `api` 暴露的路径。

课表纯计算用 `./gradlew :contracts:schedule:test :contracts:schedule:jar` 独立验证。学校解析用 `./gradlew :adapters:sdju-seats:test :adapters:sdju-map:test :adapters:sdju-card:test :adapters:sdju-epay:test :adapters:sdju-electricity:test :adapters:sdju-academic:test :adapters:sdju-notice:test :adapters:sdju-schedule:test` 独立验证。学习通与驿站可运行 `./gradlew :adapters:chaoxing:test :adapters:taobao:test :features:study:test :features:station:test`，分别检查来源解析、作业展示和件数复用。应用侧保留周视图、日历、小组件与备份集成测试。`ScheduleContractIntegrationTest` 读取 [旧版合成备份](../app/src/test/resources/schedule-v6.b64)，该样本由拆分前的 `5bc15f4` 使用虚构账号和课程生成。保留原样本以验证旧档兼容，新增格式应另加样本。

新增模块时在 `settings.gradle.kts` 注册项目，并在子工程应用 [build-logic](../build-logic/build.gradle.kts) 的约定。纯 Kotlin 库使用 `sdjupocket.jvm.library`，Android 库使用 `sdjupocket.android.library` 并声明自己的 namespace。需要 Compose 时在 Android 约定后追加 `sdjupocket.android.compose`。应用身份、版本及发布配置继续由 `:app` 管理。项目依赖允许范围见 [FoundationPlugin](../build-logic/src/main/java/pocket/conventions/FoundationPlugin.java)。

修改构建约定或依赖边界时，另跑以下两项。脚本先把真实的 `:platform:api` 和 `:platform:runtime` 生产源码复制到独立 JVM 工程，运行[空宿主测试](../tools/foundation/EmptyHostTest.kt)，不引入学校适配器、Android 应用或业务契约。另一个临时工程编译 Kotlin/JVM 和 Android Compose 示例，并注入测试失败和越层依赖。共享 `api` 中继须保留上游的 Debug 或 Release 限制。被跳过的测试与缺失的测试一样会中止验证。脚本只有识别到预期失败才通过。使用 JDK 21，设置 `JAVA_HOME` 和 `ANDROID_HOME`，首次运行需要下载示例依赖。

```bash
./gradlew "-Dorg.gradle.java.home=$JAVA_HOME" :build-logic:validatePlugins
python3 tools/foundation/test_build.py "-Dorg.gradle.java.home=$JAVA_HOME"
```

PowerShell 用 `.\gradlew.bat` 和 `python`，并将命令中的 `$JAVA_HOME` 替换为 `$env:JAVA_HOME`。单测报告在 `app/build/reports/tests/testDebugUnitTest/`，Lint 报告在 `app/build/reports/lint-results-debug.html`。Release 启用 R8 和资源压缩，默认生成 `app/build/outputs/apk/release/app-release-unsigned.apk`。正式发布仍由发布者在本机用正式密钥对这一原始文件签名并验证。

按[分支与合并流程](../CONTRIBUTION.md#分支与合并)从 `release/v1.0.x` 创建工作分支，逐次本地验证、提交并推送。默认无需查询或等待远程 CI。

[Android CI](../.github/workflows/android-ci.yml) 只在 `main` 和形如 `release/v1.0.x` 的版本分支推送时自动运行。手动补跑也会在签出代码前核对完整分支名，版本分支只接受两段数字和末尾的 `x`。功能分支不执行构建、签名或 Telegram 构建通知。PR 和标签不触发 Android CI。

在 **Artifacts → SDJUPocket-APKs** 下载构建产物。版本分支新上传的产物保留 3 天，`main` 沿用仓库默认期限。此设置不改变既有产物、正式 Release 附件或已发到 Telegram 的文件。

### CI 测试包签名

在 GitHub 仓库 **Settings → Secrets and variables → Actions → Repository secrets** 新增下列值。密钥库和密码均须妥善离线保管。切勿将任何密钥提交到仓库。正式发布密钥和个人调试密钥不得上传到 Actions。

| Secret | 内容 |
| --- | --- |
| `CI_KEYSTORE_BASE64` | CI 专用 PKCS#12 文件的单行 Base64，别名固定为 `sdjupocket-ci` |
| `CI_KEYSTORE_PASSWORD` | CI 密钥库及私钥共用的密码原文，无需 Base64 编码 |

- 两项只传给 [签名步骤](../.github/scripts/sign_ci.py)。脚本在运行器临时目录解码密钥，使用 Build Tools 37.0.0 对齐并签名，核验证书 SHA-256、APK 签名和对齐后输出 `SDJUPocket-ci-<短哈希>-release.apk`。Gradle、本地正式发布及 Release Notify 均不使用这两项。
- 两项都为空时兼容未配置的仓库，Actions 显示警告，存档保留 Debug 与未签名 Release。仅填一项、密码错误、签名或指纹不符时任务失败，不上传 APK。配置完成后可手动运行 Android CI 验证。
- 仅使用同一签名和相同包名的后续版本覆盖安装。更换 CI 密钥须同步更新脚本中的公开证书指纹，旧 CI 包无法直接升级。不要将 CI 测试包改名上传为正式版。
- 分支过滤控制构建触发范围。仓库 Secrets 应仅对可信写入者开放，变更工作流及脚本时审查密钥使用范围。

### Telegram 通知

仓库 Secret `TELEGRAM_BOT_TOKEN` 和 `TELEGRAM_CHANNEL_ID` 用于频道，`TELEGRAM_GROUP_ID` 用于正式发布群组。Android CI 开始时向频道发送消息，结束时更新结果和产物链接。成功时回复 Debug 和已签名的 CI Release，未签名的 APK 不发到频道。失败或取消时只更新状态。通知故障不改变构建结果。

[Release Notify](../.github/workflows/release-notify.yml) 在正式版发布时读取 Release 正文和 `SDJUPocket-v*.apk`，发送至频道和群组。跳过预发布版本，已发布版本可在 Actions 手动填写 tag 补发。修改分支筛选、签名或[通知脚本](../.github/scripts/telegram_notify.py) 后，用 Bash（Windows 可使用 Git Bash）和 Python 运行 `python -m unittest discover -s .github/scripts -p 'test_*.py'` 进行离线测试。

| 改动 | 建议覆盖 |
| --- | --- |
| 登录与会话 | 正常登录、凭据或会话失效、退出后旧请求返回、一个账号退出后换另一个账号，观察状态和缓存归属 |
| 概览与课表 | 冷启动缓存、断网、跨周与跨节次、各卡片刷新失败、离开详情返回原标签 |
| 达达码 | 用合成数据验证原图与缩小后解码、图标迁移、入账去重、余额请求失败和离开页面后清空。确认退出恢复亮度、过期或刷新失败时旧码消失 |
| 宿舍用电 | 两个房间切换、并发刷新、零值和缺失值、离线重开、导入失败恢复及分别退出授权和移除组件；趋势图和日历往前翻到最早的数据、缺数据的日子、补全中途断网或令牌过期后继续 |
| 备份与导出 | 用两个模拟账号和两个房间导出，逐一测试密码错误、改动密文、账号不符、退出、提交前中断和重复导入。检查零余额、未知用量、新旧课表、学习通未勾选及已有登录的保留行为 |
| 学习通 | 横竖屏登录、授权切换、会话过期、无课程或考试、缺字段、长课程名、临期边界和两个排序方式 |
| 菜鸟驿站 | 从两个入口登录与退出、登录过期、切账号、切后台再返回、空列表、条码与列表独立重试、运单查询、核验取消及超时后防止重复提交 |
| 校园卡 | 空流水、充值、退款或异常金额、重复刷新、账号隔离及离线余额快照；五个时间范围、全部流水滚动加载、补全中途断网后继续 |
| 座位预约 | 切换类型、日期、时段与场馆，分别查看当前预约和两类历史。停用表单后验证只读查询，启用后只检查到确认页 |
| 校园地图 | 旧缓存离线读取、地点同步失败和切换校区。检查拒绝权限、仅粗略定位、关闭定位模块和前后台切换 |
| 外观与组件 | 浅色、深色、无壁纸、壁纸不透明度 0% 和非零值、低版本降级、悬浮顶栏与悬浮底栏各自的模糊/悬浮组合及液态玻璃开关、手势返回和大字体；磨砂顶栏内外壁纸亮度一致；壁纸裁剪的缩放、拖动、横竖图、带旋转信息的照片和取消 |

### 校园卡本地查询

概览用 `idx_card_account_time` 汇总今日、本周和本月消费，在详情页才计算各时段汇总与前五名商户。流水明细按时间、主键倒序并使用 SQL `LIMIT`，区间合计和总数覆盖完整区间。修改 `CardTx.isSpend()` 或充值口径时同步检查 `AppDatabase.cardStats`、`cardPage` 和 `CardTotals`。

在 MEIZU 20 的隔离 Debug 包中用 1 万笔虚构流水测试，每天 20 笔，共 50 个商户，每 10 笔含一笔充值。预热 2 次后取 9 次中位数。读取全部记录、计算今日消费和商户排行的基准用时 54.60 ms。新概览查询 0.41 ms，详情汇总与商户统计 16.70 ms，读取前 50 条及全区间合计 2.66 ms。仅计本地查询和相应计算，未计网络和绘制。

### 冷启动后的首次切页

在 MEIZU 20（Android 16）上，以 `90ed4fb` 为基线，使用独立包名的 Release 测试包和离线样例数据。每次重启进程后，依次点击学习、达达码、课表、更多、概览，点击间隔 950 毫秒。学习通未关联，课表每周有 15 个课程块。每个配置各跑三次，按 `FrameMetrics` 的预期垂直同步时间选取松手起 450 毫秒内的帧，取每轮最大 `TOTAL_DURATION` 的中位数。数值单位为毫秒。

| 配置 | 学习 | 达达码 | 课表 | 更多 | 概览 |
| --- | ---: | ---: | ---: | ---: | ---: |
| 默认外观，优化前 | 67.3 | 32.9 | 165.5 | 52.7 | 36.8 |
| 默认外观，优化后 | 61.5 | 30.1 | 78.6 | 35.2 | 39.9 |
| 壁纸取色、卡片模糊和液态玻璃底栏，优化前 | 80.0 | 35.8 | 187.3 | 60.8 | 48.4 |
| 同一组特效，优化后 | 67.5 | 33.6 | 94.3 | 55.5 | 40.0 |

- 开启上述特效时，课表进场窗口内的峰值绘制耗时中位数从 104.7 降到 45.3 毫秒，GPU 峰值耗时中位数从 7.1 变为 6.9 毫秒。相邻周的部分开销移到转场后，松手后 450～900 毫秒内的最慢帧中位数从 23.1 升至 41.0 毫秒。回归时也要在进场时立即横滑和快速切走。
- 测试入口的首次绘制从 174 变为 203 毫秒，壁纸主题色在首帧即生效，原先首帧后还需约 210 毫秒才应用。该计时从测试 Activity 创建起算，未覆盖系统启动进程的时间。
- 这些样本用于定位开销。不同机型、调试构建、真实账号的作业列表及联网刷新可能有不同表现。

### 详情页切换与返回

在 MEIZU 20（Android 16）上比较 `302b65e` 和 `b9c6816`。使用独立包名的 Release 测试包，保留方法名以辅助调用栈采样，关闭联网。系统动画倍率保持 1.5 倍，模拟账号有 3 项作业和每周 14 个课程块。两组均启用悬浮液态玻璃底栏，第二组额外使用本地壁纸和 68% 不透明度的模糊卡片。

每次重启进程，首次点击前等待 1.9 秒。依次进入学习、课表、更多、外观、返回、备份、返回、概览、学习、课表、教学日历、返回、更多、外观、返回、概览。测试 Activity 在应用窗口内分发点击，按住约 52 毫秒，松手后等待 1 秒再点击。按 `FrameMetrics.INTENDED_VSYNC_TIMESTAMP` 归入每次点击，从松手前 10 毫秒到下一次按下前取最大 `TOTAL_DURATION`，表格为三轮峰值的中位数，单位为毫秒。栈采样单独运行。

| 路径 | 玻璃底栏改动前 | 改动后 | 壁纸与模糊改动前 | 改动后 |
| --- | ---: | ---: | ---: | ---: |
| 首次进入学习 | 65.3 | 65.8 | 72.6 | 74.3 |
| 学习 → 课表 | 45.7 | 50.8 | 55.7 | 51.9 |
| 课表 → 更多 | 38.2 | 35.3 | 50.0 | 49.0 |
| 更多 → 外观 | 52.3 | 54.4 | 76.5 | 72.6 |
| 外观 → 更多 | 68.8 | 24.6 | 65.2 | 37.4 |
| 更多 → 备份 | 42.1 | 42.0 | 48.4 | 47.5 |
| 备份 → 更多 | 56.2 | 19.1 | 72.8 | 32.1 |
| 再次进入学习 | 26.4 | 37.8 | 45.0 | 42.1 |
| 再次进入课表 | 42.3 | 42.6 | 51.8 | 46.9 |
| 课表 → 教学日历 | 62.3 | 67.8 | 80.3 | 75.0 |
| 教学日历 → 课表 | 73.2 | 34.4 | 82.9 | 39.8 |
| 再次进入外观 | 49.7 | 52.9 | 56.8 | 52.9 |
| 再次从外观返回 | 59.2 | 33.1 | 67.5 | 39.1 |

- 返回时原本会重新组合主页面并测量可见内容。只开液态玻璃底栏时，从外观返回的绘制阶段峰值中位数为 57.6 ms，改动后为 8.4 ms。主线程采样还捕获到 Miuix 高光随页面销毁和重建，同步注销和注册传感器。复测中切页期间未再采到这些调用。采样不能单独量化每次传感器注册的成本。
- 根导航保留当前主页面及其底栏，详情稳定后不放置主页面，返回时复用布局。在 `b9c6816` 中只有根导航启用保留模式，切换底栏时仍卸载离开的标签。玻璃高光在同一个主页面共享一份倾斜状态，关闭玻璃时不创建监听。代价是详情打开期间仍保留一份主页面组合和启用中的玻璃监听，应用进入后台仍由生命周期管理。
- 首次进入仍有新页面的组合、文字测量与绘制开销。课表还会在入场结束后准备相邻周。底栏切换和正向进入未观察到一致改善。测试过外观分组懒加载与日历节点简化，前者增加了首次进入开销，后者收益不稳定，均未保留。
- 回归覆盖从更多进入外观、备份及返回，课表打开教学日历、选择新周和回到本周。隐藏层不应接收点击、暴露无障碍节点或抢占系统返回。预测性返回还需检查真实手势的取消、提交以及带壁纸时的裁剪。
- 嵌套转场回归可从「更多 → 登录信息」打开学习通账号，分别从左右边缘预测性返回，再次打开同一账号页或切换到其他账号页。连续执行三轮，检查新页从右侧滑入时始终覆盖旧页，标题和卡片同步移动。再检查中途取消仍可操作详情、松手提交后可立即点开下一页，以及点标题栏返回后再次进入的效果。

### 底栏重复切换与首次布局

以 `b9c6816` 为基线，在同一台 MEIZU 20 上重复上述 16 步。第一组只开启玻璃底栏，第二组再开启壁纸和卡片模糊，每个版本每组重启三次。第三组保持壁纸和模糊开启，每轮重新安装测试包，按旧→新、新→旧、旧→新的顺序复测。表中为每步最长帧的中位数，单位为毫秒。不同轮次受系统调度和渲染队列影响，请在同组内比较。

| 路径 | 玻璃底栏改动前 | 改动后 | 壁纸与模糊改动前 | 改动后 | 交替复测改动前 | 改动后 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| 首次进入学习 | 85.1 | 69.5 | 98.4 | 85.4 | 100.0 | 88.9 |
| 学习 → 课表 | 48.6 | 49.4 | 70.7 | 51.1 | 65.3 | 78.8 |
| 课表 → 更多 | 53.5 | 37.4 | 59.2 | 47.1 | 56.4 | 58.4 |
| 更多 → 外观 | 75.0 | 75.2 | 108.3 | 114.6 | 84.7 | 102.1 |
| 外观 → 更多 | 27.7 | 28.6 | 45.1 | 39.2 | 37.8 | 43.2 |
| 更多 → 备份 | 46.8 | 62.7 | 64.0 | 72.7 | 56.0 | 66.7 |
| 备份 → 更多 | 22.9 | 27.3 | 35.2 | 38.4 | 30.1 | 34.6 |
| 更多 → 概览 | 34.7 | 27.1 | 44.1 | 36.2 | 40.2 | 31.3 |
| 再次进入学习 | 43.7 | 29.5 | 54.6 | 36.9 | 47.8 | 33.2 |
| 再次进入课表 | 33.6 | 33.7 | 47.7 | 44.5 | 58.6 | 46.5 |
| 课表 → 教学日历 | 69.4 | 74.6 | 81.2 | 94.7 | 87.9 | 86.9 |
| 教学日历 → 课表 | 33.0 | 38.3 | 44.3 | 51.6 | 51.0 | 52.6 |
| 再次进入更多 | 35.7 | 35.4 | 38.7 | 40.3 | 47.8 | 39.4 |
| 再次进入外观 | 39.6 | 53.0 | 62.4 | 78.6 | 71.9 | 77.4 |
| 再次从外观返回 | 21.9 | 30.2 | 38.3 | 45.5 | 47.3 | 47.1 |
| 最后返回概览 | 35.9 | 25.5 | 40.4 | 42.6 | 48.7 | 37.6 |

- 对比 `DRAW_DURATION` 阶段的单步峰值中位数，只开启玻璃底栏时，再次进入学习为 16.7 → 3.7 ms，课表为 20.6 → 8.2 ms。开启壁纸和模糊后分别为 19.5 → 3.9 ms 和 24.8 → 8.5 ms。
- 统计访问过的底栏标签之间的 5 次切换（第 8、9、10、13、16 步），三轮合计超时帧数 / 总帧数。只开玻璃底栏时为 15 / 902 → 6 / 905，壁纸模糊下为 16 / 899 → 7 / 912，交替复测为 18 / 892 → 8 / 907。按每帧的 `TOTAL_DURATION > DEADLINE` 计，不能直接换算成用户看到的掉帧数。
- 再次进入学习时，3 组的峰值中位数均下降。切回课表时绘制开销降低，首次进入的耗时在两组壁纸测试中变化方向相反。首次打开备份以及再次打开外观在三组中均变慢。对这些详情页，应单独检查组合和测量成本，不能将重复切换的结果推广到全部页面。详情页切换时底层标签沿用根壁纸的采样层，避免为所有保留页面切换模糊来源。
- 主页面最多保留四个标签的组合。交替复测在每轮末尾回到概览后通过 `dumpsys meminfo` 采集进程总 PSS，中位数为 130.8 → 129.5 MiB。该采样包含图形内存，未控制垃圾回收时机，无法单独量化页面的常驻成本。
- 真机离线回归覆盖快速连点后最终选中的标签、课表横滑切周和日历跳转、考试与周数保持、外观和备份返回、隐藏页无障碍节点。按列绘制前后的同周截图中，星期标题和课程网格逐像素一致。ADB 左右边缘滑动能返回概览，短滑停留在当前页。尚未实测手指跟手感、真实账号刷新和低内存设备。

常见定位顺序为确认设备和变体，确认入口、账号及房间归属，再检查页面状态、缓存时间和服务错误分类。遇到请求失败，优先用脱敏的状态和最小模拟样本复现。`tools/recon/` 和 M 系列文档适合阅读历史背景，实际接口与验收状态以对应客户端、已提交测试和专项记录为准。

## 首次使用和本地模式

`MainScreen` 通过 `AccountContent` 判定当前身份。已有会话直接打开对应工作区。未登录时由 `StartFlow` 选择欢迎、起始布局、登录或本地模式。安全启动只允许普通登录。取消登录时清除输入，保留起始布局草稿。

- `StartWindow` 属于单个窗口。登录成功时先发布本次会话代次和目标，再发布登录完成状态。窗口接纳账号前等待登录结束并核对代次。只有完成该次登录的窗口能提交起始布局。另一窗口继续使用已有身份时忽略布局选择。
- `WorkspaceStore.open` 在同一次同步操作中检查已打开的实例、主文件、上一版快照和旧版概览。首次创建时由 `StarterLayout` 生成完整的卡片列表与显隐，保留底栏的概览和更多。写入失败会提示布局暂存内存。导入备份和修改工作区沿用原流程。
- `LocalHomeScreen` 读取 `local_mode` 偏好，布局与时钟选项独立于校园工作区。外观和设备安全设置共用。`LocalScheduleStore` 在 IO 线程读写 `noBackupFilesDir/local-mode/schedule.json`，以快照校验拒绝过期编辑。手动课随教学周移动，ICS 课保留日期，学期必须覆盖所有课程。预览只放在窗口内存中。
- `LocalPluginStore` 在 `noBackupFilesDir/local-mode/extensions` 下复用声明式包读取、设置校验与渲染。只接受无权限的本地包，概览最多展示三张扩展卡片。安装、设置和移除都要核对当前快照。校园账号的插件授权、目录缓存与这些文件互相独立。

回归时用无登录状态测试首次打开、取消并返回、重建页面和离线重开。用两个窗口验证自定义选择不会覆盖原布局。再验证从本地请求校内服务、从欢迎页恢复备份和安全启动。相关用例见 `StartFlowTest`、`StarterLayoutTest`、`LocalScheduleTest`、`LocalPluginStoreTest`。

## 工作区与备份

工作区编辑器复用原来的概览设置路由。入口由模块清单生成，个人布局决定顺序、入口类型和起始页。概览和更多始终保留，微件临时打开的隐藏标签在离开后消失。关闭模块优先于工作区设置。选择已停用的微件会进入内置组件。

- 卡片实例以 UUID 区分。页面按实例渲染，数据请求按类型去重。课表共用课程索引和规则，驿站的多个待取件摘要共用一份计数。
- 每个校园账号使用独立的私有文件。旧布局首次迁移时确定性生成实例 ID。写入前校验原快照，保留上次有效配置。单个实例无法迁移时只重置该实例的显示配置。安全启动不改磁盘布局，仍须经过锁屏和校园账号检查。
- 概览和网格编辑器都在过滤隐藏、禁用和缺失实例后调用 `overviewGrid`。左右各留 16 dp，列间距 12 dp，每格至少 146 dp，字号放大时同比提高门槛。空间不足时保留原始顺序，禁止将临时单列写回方案。自动宽度仅在视口至少 612 dp、字体比例不超过 1.25 时配对相邻的宿舍电量和校园卡。
- 每行用视觉首项的实例 ID 做列表键。`OverviewViewport` 结合行偏移和两格各自的实测高度判断可见性。插件先按实例和能力过滤，再挑选可见的读取者。同一行的两个实例可以访问不同投影，短卡离屏不影响仍可见的相邻卡片。单列扩展页面沿用自身的列表键。
- 公开 JSON 模板 v1 和 v2 上限均为 64 KiB，仅含布局及内置选项。导出时剔除自定义底栏快捷入口和文件夹、默认课表视图、卡片展示组件、插件配置与备注，导入时拒绝附带这些字段的模板并重新生成合法模板的实例标识。个人加密备份从 v10 起可保存最多 1 MiB 的工作区对象。含卡片展示组件时为 v19，否则含定时自动化时为 v18，否则有自定义卡片宽度时为 v17，否则使用底栏快捷动作或文件夹时为 v16，否则有默认课表扩展时使用 v15，其他含插件配置的备份使用 v12，这些版本均可同时包含本地提醒规则和壁纸。新设备原样还原，已有方案同 ID 取较新修订，同修订优先本机。缺少组件不会触发安装或联网。

### 底栏入口和返回行为

- `Workspace.tabs` 存储 2 至 5 个有序标识。常驻页面沿用模块提供的稳定 ID。快捷入口用 UUID 指向 `navigation` 中的 `NavShortcut`。无文件夹名称时恰有一个目标。文件夹有 1 至 8 个有序且不重复的目标，不允许嵌套。复制方案时重新分配 UUID，目标保持不变。
- [入口解析](../app/src/main/java/com/sh1roko/sdjupocket/ui/screen/NavigationEntries.kt)由工作区预览和实际底栏共用。允许模块已登记的动作、当前目录可打开的扩展页和宿主达达码。禁止直接解析任意路由名称、链接或类名。停用模块、切校和撤销授权后隐藏无效目标，保存时保留引用。概览动作仍由 `Workspace.actions` 管理。
- 页面才会进入 `MainTab` 序列。通过微件访问未常驻的标签时，若已占满五格，临时替换最后一个快捷入口，离开标签即恢复。快捷动作复用详情栈，返回时保持原选中页和滚动位置。教学日历中主动选择教学周时仍按用户选择跳转。
- 付款码始终由宿主绘制。`QuickPayment` 仅在本次支付模块激活期内有效，窗口重建不自动恢复。进入自定义或退出页面时将付款页标为非活跃，沿用既有轮询与亮度管理。工作区文件不能直接指定快捷入口为启动页。

## 声明式卡片与页面

- `extensions/PluginCodec` 从受限的 ZIP32 字节流生成封闭的节点树。限制归档 4 MiB、展开 8 MiB、256 个文件、每卡 64 节点与 16 层深度。每账号最多 16 个包，共享 24 MiB，计入上版和暂存的新包。首版关闭脚本、联网与任意动作。样例位于 `app/src/test/resources/plugins/exam-countdown`。
- `PluginStore` 按账号串行处理、按快照身份检查并发。在 IO 线程校验和同步暂存文件，进入会话提交锁后只发布指针。替换须确认被替换包的摘要，原权限不继承。上一版损坏时禁止回滚，当前包损坏时整项隔离，移除后再安装。安全启动仅在进入管理页时读取安装目录。
- `PluginSurface` 只对启用并已获授权的包构造卡片和页面。插件应用于概览和独立页的方式见[声明式插件页面](FOUNDATION.md#声明式插件页面)。宿主按独立权限渲染下一场考试、考试摘要、下一节课、本周课表或待交作业摘要。只有本周课表节点能显示上课地点。插件不能接收原始课程、凭据或接口响应。
- 页面由包内卡片 ID 组成，无单独权限。引入页面需声明最低 API 3。入口卡不能再用于构成任何页面。`openPage` 只指向同包页面。`openExams` 进入宿主考试页，不向插件返回数据。
- 引入 `settings`、`ifSetting` 或 `settingText` 需最低 API 4。每个配置版本是卡片自己的正整数。安装时校验全部分支，显示时由 `CardBinding.configured` 解析当前实例。隐藏的子树不会单独触发课程、考试、作业读取或动作。顶栏刷新与页面展示使用同一组配置，内置观察者的生命周期保持独立。
- 新增读取能力先在 SDK 定义依赖、最低 API、权限和显示范围，再在 `PluginCapability` 登记。安装指针按显式位号分配，不能重用已有位或依赖枚举顺序。宿主先检查包、账号、来源和模块启用周期，再以实际可见节点决定是否读取。流式更新用 `capture`，挂起读取用 `read`，消费时用 `valueFor` 核对能力与有效期。禁止将快照写入插件配置、备份或日志。
- `examSummary` 使用 API 7、`academic.exams.summary` 1.0.0 与独立的 `academic.exams.summary.read`（安装指针第 5 位）。旧的 `academic.exams.read` 继续仅用于下一场考试与原按钮。新节点独占卡片根，不声明自定义设置。`details` 为非空行数组，`place`、`seat`、`type`、`count` 必须各一次。默认值为 `[["place","seat"],["type","count"]]`。宿主负责选择和排序、是否显示各字段、总数、缓存提示与点击目标。作者只能改变详情的行分组与排列，无法拿到原数据。
- [展示组件选择](../app/src/main/java/com/sh1roko/sdjupocket/ui/screen/CardPresentation.kt) 按节点能力匹配内置卡片。私有工作区记录完整卡片 ID 和来源。授权、启用、来源和教务模块状态都匹配后才取用声明，复用原生摘要的数据和刷新，保留位置、宽度和四个开关。可在工作区切回内置，停用、卸载、撤权、来源不匹配和扩展恢复模式都自动回退。普通插件卡升级为展示组件时必须显式确认转换。带此选择的个人备份 v19 可同时包含壁纸与定时自动化。恢复仍需重新安装、授权与启用。
- 需要验证独立组件时，在本地 Gradle 测试中指定 `-PofficialExamPackage=../SDJUPocket-Components/dist/catalog-4/exam-summary-0.1.0.sdplugin`。该候选文件仅作为测试输入。常规构建不依赖同级仓库，使用社区标识的独立样例验证同一契约。
- `scheduleWeek` 要求 API 6、`schedule.week` 1.0.0 与 `schedule.week.read`。每卡最多一个节点，隐藏分支也计入。日期由宿主按照校园时区确定，不接受插件传入的日期或来源。通过 `localWeek` 获取同一份离线合并结果，过滤无效名称与时段后，每日最多渲染 16 次课，超出部分提示数量。对照 [SDK 周课表样本](../vendor/sdk/compat/api6/schedule-week.json)检查跨年、同时间排序、字段清理和未缓存日期。
- `nextAssignment` 从 API 5 起可用，必须声明 `study.assignments` 依赖和 `study.assignments.read` 权限。只有宿主能在当前账号下同步学习通。独立插件页和概览与学习标签共用学习模块的 `StudyViewModel`，不创建插件专用客户端、不持久化作业列表。概览已有内置作业卡时沿用它的加载策略。插件的显示开关不影响内置卡。
- [作业摘要](../app/src/main/java/com/sh1roko/sdjupocket/ui/screen/PluginAssignment.kt)按学习页相同的 `isDue` 和 `isUrgent` 规则处理，过滤当前时刻已截止的记录，同刻截止取原列表第一项。标题和课程名归并空白及控制字符，分别限 80 个 UTF-16 码元。时间按上海时区格式化，剩余时间按整分钟向下取整。时间变动只在本地重算，不触发服务请求。
- `PluginEditorKey` 将恢复的输入绑定到本次登录、工作区及其修订、具体卡位、包摘要和安装来源。`SessionStore` 的随机窗口标识保留至本次登录结束，自动续期不变。它仅用于 UI 恢复，写入仍要核对账号代次、模块和原始快照。工作区里的「应用」只写草稿，概览或插件页的「保存」直接更新当前方案。
- 私有工作区按内容选择最低版本。任一方案的卡片（含隐藏实例）选择展示组件时使用 v6。未选择展示组件但有显式 `width` 时使用 v5，取值为 `full`、`half`、`left` 或 `right`。自动宽度省略该字段。公开模板仅按导出方案的宽度选择 v2 或 v1。私有工作区无显式宽度、含 `navigation` 时使用 v4，否则有 `scheduleView` 时使用 v3，其他有插件设置的工作区使用 v2，其余使用 v1。每方案最多 64 个概览实例和 512 个页面卡片设置。页内用完整页面 ID 和完整卡片 ID 定位，概览用实例 UUID 定位。复制方案和卡片后分别编辑。公开模板导出不会携带私有插件配置，移除插件不会删除保留位置的备注。
- 复验时按 [SDK 指南](https://github.com/sh1roko516/SDJUPocket-SDK/blob/62d3268290e1e9bd12adb0d3873ea37ca438b81c/sdk/README.md#把几张卡片组合成插件页面)生成课前手册。在测试账号中安装、授权并启用，分别从「更多」、概览卡片和工作区动作打开页面。进入考试详情和扩展管理后返回，确认停留位置。撤权后隐藏所有入口，重新启用后检查快捷动作排序和卡片位置。恢复模板到空设备，确认安装包与权限没有被恢复。

在 [作业便签示例](https://github.com/sh1roko516/SDJUPocket-SDK/blob/62d3268290e1e9bd12adb0d3873ea37ca438b81c/sdk/README.md#展示最近一份待交作业)中复验两份概览卡片与插件页。在「工作区 → 卡片」中隐藏内置「作业」卡和其他读取作业的卡片，添加两份示例卡并保存工作区。关闭它们各自的「显示待交作业」开关，确认两张卡上都只显示提示，手动刷新概览时不发起作业查询。再进入插件页，核对最近作业、课程、待交总数与学习页一致。模拟断网时，已有结果应标记更新失败，结果过期后仍要保留失败提示。首次无数据时应提供重试入口。切换学习通账号、撤权或停用模块后不能展示旧账号的作业。

### 验证可替换的周课表页面

- `PluginSurface.weekPage` 对各来源执行相同检查。页面应可打开，至少一张可见卡片获准读取本周课表。混用待确认的设置、作业、考试、下一节课或考试跳转的页面不能作为默认课表。新增能力时同步审阅这条限制，避免打开课表触发无关服务。
- `Workspace.scheduleView` 记录完整页面标识和安装来源，复用 `SettingsOrigin` 校验。来源变更不能继承选择。课表内的页面与独立页共用设置，概览卡片仍按实例保存。冷启动等扩展判定完成再决定展示哪一页。目标日期优先于默认视图，临时切换不保存到工作区。
- 在同级的 [组件仓库](https://github.com/sh1roko516/SDJUPocket-Components) 根目录执行 `python -B tools/release.py build`。回到应用仓库根目录运行下列联调。构建目录号或包版本变化时请对应修改路径。

```powershell
.\gradlew.bat --offline :app:testDebugUnitTest "-PofficialWeekPackage=../SDJUPocket-Components/dist/catalog-4/week-view-0.1.0.sdplugin" --tests "*PluginCatalogStoreTest" --tests "*SchedulePresentationTest"
```

测试按本地文件加载组件，不打入 APK。测试目录使用临时密钥，升级包由测试合成。官方入口须拒绝该签名。手动导入单个包只获得本地来源身份，不能代表通过正式目录安装或更新。

## 上海电机学院数据适配器

[SDJUPocket-Adapter-SDJU](https://github.com/sh1roko516/SDJUPocket-Adapter-SDJU/tree/59e5335d0566b5dbd2f16300e0f294b3ec1a8059) 独立维护以下实现。主仓编译审核过的源码快照，复用同一份 SDK 契约和 `:core:common` 的 JSON 读取函数。只开发 Android 应用时无需检出另外两个仓库。原生适配器更新随 APK 交付。

| 独立仓库 | 主应用快照 | 用途 |
| --- | --- | --- |
| `:seats` | [空间预约 0.1.0](../adapters/sdju-seats/lock.json) | 只读查询参数、预约状态、日期和时间段 |
| `:map` | [校园地图 0.1.0](../adapters/sdju-map/lock.json) | 校区、GeoJSON、校园地点和兼容格式 |
| `:card` | [校园卡 0.1.0](../adapters/sdju-card/lock.json) | 校园卡余额与流水组合、交易类型及金额映射 |
| `:epay` | [epay 0.1.0](../adapters/sdju-epay/lock.json) | 交易表格、会话提示、校园卡余额与房间电费响应 |
| `:electricity` | [用电 0.1.0](../adapters/sdju-electricity/lock.json) | 房间核对、抄表分页、同日读数和余额可信度 |
| `:academic` | [教务 0.1.0](../adapters/sdju-academic/lock.json) | 教务菜单、考试安排、已公布成绩、重修标识和培养方案完成情况 |
| `:schedule` | [课表 0.2.0](../adapters/sdju-schedule/lock.json) | 教务查询、学期过滤、课程解析、教学周和旧缓存校验 |
| `:notice` | [资讯 0.1.1](../adapters/sdju-notice/lock.json) | 校务公告、一周安排、校内通知和正文解析 |
| `:json` | [共用解析](../core/common/src/main/kotlin/com/sh1roko/sdjupocket/core/common/BoundedJson.kt) | 独立构建时提供限深和重复字段校验。应用核对相同源码，只编译一份 |

### 使用独立发行包

学校仓库可以将八个业务模块和共享 JSON 模块一起发行，各模块仍独立编号。主应用接受 `sdju-sources.zip` 中经过审阅的源码与测试。`sdju-maven.zip` 供独立 JVM 工程使用。手机的插件管理器不加载这两种包。主应用更新学校适配器后需要重新构建 APK。

从[适配器发行页](https://github.com/sh1roko516/SDJUPocket-Adapter-SDJU/releases)选择具体版本。首次发行前可以使用适配器仓库的 `tools/package_release.py` 在本地构建。核对发行提交和源码差异，再从可信的复核记录取得 `sdju-sources.zip` 的 SHA-256。可以在已审核的对应提交中运行 `python -B tools/package_release.py --verify-sources <下载文件>`，按字节重建源码包并取得摘要。同一下载位置的摘要只用于检查下载是否完整。

下例在主仓根目录仅更新地图。将 `FILE` 和 `DIGEST` 替换为文件路径与已复核的 64 位十六进制摘要。

```shell
python -B tools/sdk/sdju.py --module map --bundle FILE --sha256 DIGEST --preview
python -B tools/sdk/sdju.py --module map --bundle FILE --sha256 DIGEST
python -B tools/sdk/sdju.py --module map --bundle FILE --sha256 DIGEST --check
python -B tools/sdk/sdju.py --check
```

- `--preview` 使用与写入相同的检查，列出预计改动的相对路径。`--check` 验证当前内容已经与指定来源一致。省略 `--module` 将处理八个业务模块。选择 `card` 或 `epay` 会同时检查两者。
- [发行包读取器](../tools/sdk/school_release.py)只在内存读取宿主清单中的普通文件。格式 1 使用未压缩 ZIP，整包与内容分别限制在 8 MiB。宿主不解压到工作区，也不执行包内脚本。同步前核对清单与版本记录、直接依赖、目标模块的 SDK 契约和共享 JSON 实现。新增文件和依赖需要先审阅并调整宿主清单。
- 写入时保留 Git 同步的锁文件格式，同一提交经过两种途径应产生相同结果。复查 `git diff` 并运行对应测试，确认目标模块及其依赖符合预期。回退时同样先预览已知可用的旧包，确认兼容后再写入。

### 验证其他学校实现

按[海港学院示例](../tools/sdk/README-harbor.md)在独立工程生成课表和资讯实现，再将本地 JAR 仅接到宿主单元测试。[学校装配](../app/src/main/java/com/sh1roko/sdjupocket/di/SchoolAdapters.kt)共享同一学校选择，没有教务适配器时不开放教务入口。需要只读本地教务时须显式注册 `AcademicAdapter()`。学校切换后旧读取器无法再次发布结果。课表检验学期和周数范围，公告检验栏目、标题地址和分页位置。正式应用只注册上海电机学院。示例另验证第三学期、第六节课和手动规则的备份恢复。其他真实学校的登录与业务仍需单独接入。

#### 声明学校支持的服务

1. 在宿主组装阶段创建 [SchoolServices](../app/src/main/java/com/sh1roko/sdjupocket/school/SchoolServices.kt)，按学校 ID 明确列出已接入的服务。`Notices`、`Schedule`、`Academic` 各自要求对应适配器，缺少课表时仍需传入校历。禁止从请求失败、插件声明或磁盘偏好推断学校支持范围。其他学校不能复用上海电机学院专用的门户、用电、校园卡、付款、预约或地图实现。
2. `SchoolDirectory` 初始注册与 `ModuleStore` 使用同一份服务声明。新增学校时同时提供自己的数据源、账号策略和校历。付款依赖校园卡，地图定位依赖地图，提交预约依赖预约查询。只接入查询时保留只读视图。学习通、菜鸟、时钟的可用性由各自的账号、权限和组件开关决定。
3. [ModuleSnapshot](../app/src/main/java/com/sh1roko/sdjupocket/modules/Builtins.kt) 先按学校服务和依赖计算 `supported`，再叠加用户开关及依赖计算 `enabled`。管理页按前者解释不可用原因，页面、操作、后台任务及数据访问均按后者准入。只持久化用户停用的 ID，保留未知 ID 和暂时隐藏的布局项。备份恢复不能修改学校支持范围。
4. 选择学校时向 `SchoolDirectory.select` 传入原访问对象和目标 ID。它与开关写入共用串行队列，先更换学校访问对象和组件准入，再通知观察者并停止旧订阅，最后发布新组件快照。账号、组件、学校按此顺序获取提交锁，锁内不得发请求或通知观察者。主窗口只消费相匹配的访问对象与组件快照，避免刷新过程中销毁无关编辑状态。
5. 即使再次选中同一学校，离开前的请求也必须失效。服务在调度前捕获访问对象，提交时核对登录代次、组件激活和学校访问对象。校方同步 HTTP 请求用 `SchoolCookieScope` 传递这次访问，迟到的令牌和 Cookie 不得写回。新增异步客户端时须单独传递并检查访问对象。参见 [SchoolDirectoryTest](../app/src/test/java/com/sh1roko/sdjupocket/di/SchoolDirectoryTest.kt) 与 [SchoolSessionTest](../app/src/test/java/com/sh1roko/sdjupocket/data/session/SchoolSessionTest.kt)。

#### 注册与组合数据提供器

同一种服务可有多个显式候选项。[ProviderCatalog](../platform/runtime/src/main/kotlin/com/sh1roko/sdjupocket/platform/runtime/ProviderCatalog.kt) 保留登记顺序并拒绝重复 ID、空目录和空白的停用原因。它不改动模块的 `Offer` 唯一性规则，也不持有账号、选中项或缓存。宿主按 ID 解析，禁止以列表首项替代旧选择。

组合策略放在 [ProviderPlan](../platform/api/src/main/kotlin/com/sh1roko/sdjupocket/platform/api/ProviderPlan.kt)。`K` 是稳定的来源标识，`V` 是调用方的数据类型。平台不依赖学校、账号、Android 或业务模型。选择顺序由当前作用域提供，计划复制顺序并拒绝空列表或重复 ID。需要全部来源时，用 `catalog.resolve(plan)` 先完成准入检查，再读取。业务在提交结果前仍须检查权限、账号与请求版本。

| 目标 | 调用方负责 | 平台行为 |
| --- | --- | --- |
| 单源 | 指定 ID | `requireAvailable` 只解析指定来源 |
| 首个有效结果 | 仅在允许尝试下一项时返回 `null` | `firstAvailable` 惰性读取，首个非空结果连同 ID 返回。零值与空集合均有效，异常和取消向外传播 |
| 多源合并 | 提供一个有限窗口内的记录及业务相等键 | `merge` 按优先级匹配不同来源的第 n 次出现，保留同一来源内的重复，`originals` 存放各来源原值 |
| 区间冲突 | 给出可比较的起止点，先处理无效值 | `overlapFlags` 按原顺序标记相交的非空半开区间，首尾相接不冲突，时间复杂度为 O(n log n) |

例如，若要把两个目录的书目放在一起，可先按书目编号合并，再从 `preferred` 读取展示值。若某一次读取失败不允许换源，应由调用方抛出异常。

```kotlin
val plan = ProviderPlan(listOf("library", "import"))
val rows = plan.merge(read = { id -> booksBySource[id].orEmpty() }, identity = { book -> book.isbn })
val first = plan.firstAvailable { id -> booksBySource[id]?.firstOrNull() }
```

[宿舍用电](../features/electricity/src/main/kotlin/com/sh1roko/sdjupocket/features/electricity/ElectricityModule.kt)保留原有查询政策。小程序已经成功保存时，既不探测本地余额也不请求 epay。只有需要继续时才判断缓存和强制刷新条件。两个服务各自保留失败原因。离线读者不执行在线计划。

#### 接入课表来源

[SchoolAdapters](../app/src/main/java/com/sh1roko/sdjupocket/di/SchoolAdapters.kt) 接收 `scheduleProviders`。该学校必须先具备 `SchoolService.Schedule` 并注册课表适配器。仅注册候选项不能越过组件开关。沿用默认值时教务、手动、ICS 和表格 均可选。以下登记演示调整顺序并明确停用原因。

```kotlin
val providers = ScheduleProviders(
    ScheduleProvider.Manual.registration(),
    ScheduleProvider.School.registration(),
    ScheduleProvider.Ics.registration("示例学校未启用文件导入"),
)
```

- **读写路径**　[ScheduleProviders](../app/src/main/java/com/sh1roko/sdjupocket/data/repository/ScheduleProviders.kt) 使用 `ScheduleOrigin` 作为持久 ID。只有教务提供器可走教务缓存和刷新。手动空课表是有效内容，尚未创建的手动课表或未导入的 ICS 则必须先准备。读取声明、列出来源和预览导入不调用教务登录。
- **选择和恢复**　继续使用 `SchoolAccountId` 与 `local.v1:<学期键>`，未写入过的学期默认选教务。来源暂时不可用时保持记录，显示原因并允许用户主动选择其他来源。未知的存储格式按损坏处理，不把任意插件 ID 解析成内置来源。没有引入第二份偏好、数据库迁移或新备份格式。
- **并发保护**　使用 `SourceEdit` 表达选择、创建、导入和删除。编辑器同时携带学期修订和数据库行版本，保存时复核学校、账号、组件和旧版本，跨窗口更新后要求重新读取。刷新在成功与失败路径均校验签发时的来源修订。
- **入口与范围**　`official.schedule.view/open-sources` 跟随周视图开关，独立于 `open-calendar`。当前只有已注册的原生来源可参与合并，外部插件不能写入。增加新的持久化种类须同时设计存储、恢复、去重和权限边界。参见 [ScheduleProvidersTest](../app/src/test/java/com/sh1roko/sdjupocket/data/repository/ScheduleProvidersTest.kt)。
- **合并与归属**　[CombinedTimetable](../app/src/main/java/com/sh1roko/sdjupocket/data/repository/ScheduleComposition.kt) 保留各来源首周和规则，按日期读取。合并周序只用于显示。详情和规则编辑必须从 `originals` 回到原记录，不能使用合并周序写回。`active` 是优先来源，`overlays` 仅在多选时写入有序的逗号分隔 ID，不写顶层数组。旧单选记录可直接读取。旧版严格检查字段，不能保证读取新多选记录。
- **预览与异常**　[SourceOrderPicker](../app/src/main/java/com/sh1roko/sdjupocket/ui/screen/SourceOrderPicker.kt) 只处理选择和排序。课表在后台用本地快照计算预览，教务发布或规则变化后重新计算，提交时再核对版本。教务未缓存或规则读取失败时保留本地层，不能显示未应用隐藏规则的教务课程。使用 [合并测试](../app/src/test/java/com/sh1roko/sdjupocket/data/repository/ScheduleCompositionTest.kt) 和 [用电测试](../app/src/test/java/com/sh1roko/sdjupocket/di/ElectricityProvidersTest.kt) 检查两种接入方式。

#### 声明校区校历

1. 在学校适配器中创建一份不可变的 [SchoolCalendar](../contracts/schedule/src/main/kotlin/com/sh1roko/sdjupocket/data/model/SchoolCalendar.kt)，提供校名、校区名、时区、每日 1 至 16 个有序时段和按学年排列的 1 至 6 个学期。每个学期声明名义起始日、允许的开学月份和建议周数。学校返回的首周周一与实际周数优先。休息日按 ISO 星期编号标记，周一到周日始终保留七列。
2. 将同一份校历传给 `ScheduleAdapter` 和 `ScheduleIndex.Builder`。从账号访问对象读取校历，跨异步边界保留这次访问，切校后丢弃旧结果。旧适配器缺省使用上海电机学院的双学期五时段。新适配器用 `calendar.parseKey` 校验所属学期，避免用双学期兼容入口解析第三学期。
3. 验证学期交界前后的周视图、课表来源、离线概览、规则、提醒及小组件。ICS 浮动时间使用校区时区，带时区的事件先换算再按日期筛选。学期键与本地课表格式保持不变，备份只在目标学校校历允许的范围内生效。

### 更新学校实现

1. 在独立仓库按 [SDK 版本记录](https://github.com/sh1roko516/SDJUPocket-Adapter-SDJU/blob/59e5335d0566b5dbd2f16300e0f294b3ec1a8059/gradle.properties) 执行 `python -B tools/prepare_sdk.py`。修改实现与合成样本，用 `./gradlew check publish` 检查全部模块，或用 `./gradlew :academic:publish` 单独生成教务模块及其依赖。提交后再同步。
2. 在主仓运行以下命令。以下以单独更新教务为例。课表使用 `--module schedule`，资讯使用 `--module notice`，用电使用 `--module electricity`，空间预约使用 `--module seats`，地图使用 `--module map`。`--module card` 和 `--module epay` 都会同步校园卡与 epay 两个模块。省略模块参数时处理全部模块。同步器只读取指定仓库的当前提交，不执行其中的构建脚本。多模块更新先检查所有目标，再写入源码和锁文件。若有本地改动会停止覆盖。中断后可使用同一提交重试。

```shell
python -B tools/sdk/sdju.py --module academic --from ../SDJUPocket-Adapter-SDJU
python -B tools/sdk/sdju.py --module academic --check --from ../SDJUPocket-Adapter-SDJU
python -B tools/sdk/sdju.py --check
python -B -m unittest discover -s tools/sdk
./gradlew :adapters:sdju-academic:test :app:testDebugUnitTest --tests '*Academic*' --tests '*JwglWeb*'
```

3. 审阅锁文件中的实现版本、提交、SDK 版本、契约和文件摘要。应用依赖由宿主维护。新增源码时先审阅[导入清单](../tools/sdk/sdju.py)。适配器压缩合并后，把快照和文档链接更新到正式提交。
4. [编译前检查](../gradle/sdju-adapter.gradle.kts)核对课表的四份接口文件、资讯、教务、校园卡与用电各三份接口文件、空间预约与地图各两份接口文件。使用公共 JSON 解析器的模块还须核对共用函数。只升级无关 SDK 工具无需同步这些模块。

### 空间预约与校园地图

[空间预约](../adapters/sdju-seats/src/main/kotlin/com/sh1roko/sdjupocket/data/remote/seat/SdjuSeatSource.kt)通过 `read(path, params)` 查询。主应用在 [SeatAccess](../app/src/main/java/com/sh1roko/sdjupocket/data/remote/seat/SeatAccess.kt) 限定只读路径，[SeatSession](../app/src/main/java/com/sh1roko/sdjupocket/data/remote/seat/SeatSession.kt) 负责登录、身份核对、响应大小与 JSON 校验。适配器接收成功响应的 `data`。增加查询项时同时评审宿主允许的路径、返回类型和对应的异常用例。预约操作只从已获准的表单入口发起，关闭预约写入能力不影响浏览。

[校园地图](../adapters/sdju-map/src/main/kotlin/com/sh1roko/sdjupocket/adapters/sdju/map/SdjuMapSource.kt)对临港和闵行分别请求底图与地点。宿主在 [MapAccess](../app/src/main/java/com/sh1roko/sdjupocket/data/map/MapAccess.kt) 限定公开服务的地址、查询参数和字节上限。底图上限 8 MiB，地点上限 512 KiB。下载无需学校会话，设备位置和朝向不传给适配器。

[MapQueries](../features/map/src/main/kotlin/com/sh1roko/sdjupocket/features/map/MapModule.kt)先尝试读取已解码图层，再读离线文件。文件缺失或损坏时只重新请求对应图层。解码通过后才替换文件，写入失败仍可展示本次结果。保留 `zone-{mapId}.geojson` 和 `zone-{mapId}-places.json` 两种旧文件，旧版地点裸数组可直接读取。验证时应覆盖两校区离线重开、地点损坏、撤销权限及账号切换。

### 校园卡与用电适配器

[校园卡](../adapters/sdju-card/src/main/kotlin/com/sh1roko/sdjupocket/adapters/sdju/card/SdjuCardSource.kt)通过宿主回调读取成功交易页（`tabNo=3`）。[epay](../adapters/sdju-epay/src/main/kotlin/com/sh1roko/sdjupocket/data/remote/epay/EpayHtmlParser.kt) 提供交易类型，因此两份快照必须来自同一提交。宿主按原始页长判断是否到达末页，写库时按账号和单号去重。无法识别的页面和非成功状态会中断整页，不推进进度。`transactionsUpdated=false` 表示继续显示原有流水，已取得的新余额仍可用。

[用电](../adapters/sdju-electricity/src/main/kotlin/com/sh1roko/sdjupocket/data/remote/elec/ElecPayloadParser.kt)只接收房间信息、月份和按页返回数据的回调。宿主核对账号、房间和凭据，后台补录使用独立的任务取消检查。旧接口没有分页字段时按单页读取。新接口按实际页长核对页号、总数和时间戳，最多 64 页、744 条。一个月读全后才更新补录进度。记录保留抄表日期，显示和统计时只将昨日用量前移一天。

升级后，宿主保留账号和房间的存储键。旧的页码和月份进度不再用于跳过历史，重新核对后保存带格式标记的进度。旧库未记录原始交易状态，无法从现有字段可靠区分历史的未付款记录。

### 教务菜单和成绩单

[教务适配器](../adapters/sdju-academic/src/main/kotlin/com/sh1roko/sdjupocket/adapters/sdju/academic/SdjuAcademicSource.kt)复用当前学校、账号的教务会话。宿主 [JwglWeb](../app/src/main/java/com/sh1roko/sdjupocket/data/remote/jwgl/JwglWeb.kt) 单独固定登录目标和学生页面范围，在认证、跳转与结果交付时复查读取权限。适配器读取站内路径和正文，凭据、Cookie、登录票据由宿主管理。

成绩响应必须包含目标学期。明确返回的空数组可以更新该学期，缺失学期键时由服务沿用对应旧成绩并标注刷新失败。全部学期都失败时不写入本次结果。更改解析器时用合成样本验证混合成功与失败、重开本地记录、学号冲突、考试错误页以及培养方案层级。不要把真实学生标识和网页写入用例。

### 课表与学期

[学校课表来源](../adapters/sdju-schedule/src/main/kotlin/com/sh1roko/sdjupocket/adapters/sdju/schedule/SdjuScheduleSource.kt)只向宿主传递代表月份。宿主负责教务地址、认证、响应限额、账号归属和落盘。教学日历从记录的日期及周次确定学期首周和末周。学期菜单由当前学年与已缓存学期合成，8 月还允许选择即将开始的秋季学期。没有单独的学校学期列表请求。

在线数据超过 1 MiB 时保留原课表。读取旧数据时仍可解析历史大记录，导出压缩要核对起始周、末周及逐日课程。手动课表、ICS、规则、学期选择和教学日历界面继续由宿主管理。规则、概览与小组件共用同一学期索引。

### 请求与账号

[应用联网策略](../app/src/main/java/com/sh1roko/sdjupocket/data/remote/notices/NoticeRequests.kt)独立限制允许的目标，逐跳检查公开站点、受保护站点及认证地址。公开列表只用匿名客户端，点击正文后才可在已允许校内服务的会话下进入认证流程。适配器只接收去掉查询和片段的最终地址、受限正文及延迟读取资源的句柄。宿主管理密码、Cookie、登录票据、资源读取和标题缓存。换号或退出后旧请求不能继续交付结果。

## 声明式 SDK

[表格模板示例](https://github.com/sh1roko516/SDJUPocket-SDK/tree/62d3268290e1e9bd12adb0d3873ea37ca438b81c/sdk/examples/table-mapping) 使用声明式 API 8。清单可声明 1 至 4 个 `tableMappings`。只贡献模板的包仍需写 `cards: []`。每个模板选择 `schedule` 或 `exams`，使用 `name/date/start/end` 和可选的 `place`，考试还支持 `type/seat`。同类标题、同模板列名各自唯一。模板只提供精确列名建议。宿主选择文件和模板，手动映射优先，确认前仅在内存保留预览。不得为此向扩展传递 URI、读取权限或行内容。

[SDJUPocket-SDK](https://github.com/sh1roko516/SDJUPocket-SDK) 独立维护两套接口。组件工具 0.10.0 支持声明式 API 1 至 8，开发示例与离线预览见 [SDK 指南](https://github.com/sh1roko516/SDJUPocket-SDK/blob/62d3268290e1e9bd12adb0d3873ea37ca438b81c/sdk/README.md)。学校适配器使用 [JVM 接口 0.2.0](https://github.com/sh1roko516/SDJUPocket-SDK/tree/62d3268290e1e9bd12adb0d3873ea37ca438b81c/adapter-api)，随应用编译。适配器接口版本与组件 API 级别分别演进。两者都不改变应用对脚本和外部可执行代码的限制。

构建 Android 应用只需本仓库。`vendor/sdk/` 保存应用使用的示例和兼容样本，`contracts/` 保存应用编译所需的接口。在仓库根目录运行 `python tools/sdk/sync.py --check` 和 `python tools/sdk/sdju.py --check` 即可校验同步文件，不需要访问网络或检出 SDK 仓库。

**更新 SDK 时**，把两个仓库放在同一父目录，先在 SDK 仓库完成变更和验证。清单与节点定义由 [Schema](https://github.com/sh1roko516/SDJUPocket-SDK/blob/62d3268290e1e9bd12adb0d3873ea37ca438b81c/sdk/schema.json) 维护。若修改协议，在 `SDJUPocket-SDK/sdk/` 下用 `python -B sdplugin generate` 重建 API 参考和类型提示，再运行 `python -B sdplugin generate --check` 和 `python -B -m unittest discover -s tests`。提交 SDK 变更后，在应用仓库根目录运行以下命令。

```shell
python tools/sdk/sync.py --from ../SDJUPocket-SDK
python tools/sdk/sync.py --check
git diff
```

同步命令只读取 SDK 仓库的 Git 当前提交，忽略工作区中尚未提交的编辑。检查 [lock.json](../vendor/sdk/lock.json) 中的提交、版本和 SHA-256 清单。与该提交逐项对照时执行 `python tools/sdk/sync.py --check --from ../SDJUPocket-SDK`。同步中断可以用原提交重试。若目标有本地修改，先核对并保留自己的改动。新增输入或更改适配器接口版本时，需要先审阅并更新[同步工具](../tools/sdk/sync.py)中的允许清单和兼容范围。主仓 `sdk/` 下的旧工具保留为 0.5.0 的复现基线，不再作为 Android 构建输入。

核对版本、接口和样本差异，按需修改宿主的受限解析器。Android 的 `SdkCompatibilityTest` 将[共享用例](../vendor/sdk/compat/cases.json)逐份装包并比较接受和拒绝结论。`PluginAssignmentTest` 和 Python 回放还共用[作业时间用例](../vendor/sdk/compat/api5/next-assignment.json)。提交时一并包含版本记录和同步文件。不要提交本地构建输出、个人数据或签名材料。

### 从示例安装到概览

[应用构建](../app/build.gradle.kts)中的 `preparePluginExamples` 从 `vendor/sdk/examples/` 选取 `quick-note`、`next-course`、`assignment-focus`、`week-schedule` 的 `manifest.json` 和各自的一份视图。每个 `Zip` 任务固定顺序并去除源文件时间戳，之后 `Sync` 清理已不再选择的产物。生成目录同时供应用资源和 JVM 测试读取。Android 构建不执行 Python。调试预览、私有配置和 SDK 工具不要放进 APK。

[PluginExample](../app/src/main/java/com/sh1roko/sdjupocket/extensions/PluginExample.kt) 定义四个固定来源及其预期标识、标题和权限。仅当用户选择示例才读取 APK 中的对应文件，经过 `PluginCodec` 和本地安装确认。普通文件、内置示例与签名目录分别保留入口和失败重试方式。只在本地安装且整包摘要相同时直达原详情。示例安装不替换同标识的其他包，也不参与应用升级时的数据迁移。

[PluginPlacement](../app/src/main/java/com/sh1roko/sdjupocket/ui/screen/PluginPlacement.kt) 按当前方案决定添加、显示或查看。已有多个隐藏实例时交由工作区选择。查看优先定位从概览进入的可见实例。确认写入前复核账号、安装快照和工作区，变更按原方案修订保存。工作区和插件清单不新增字段。预览、取消与查看都不写入卡片设置。

复验时先从空账号安装一张随身便签，再复制卡片，分别编辑两份文字。核对「管理 → 查看」返回原卡片。隐藏、停用、恢复、重装时检查实例标识与备注。对照 `PluginExampleTest`、`PluginPlacementTest` 和 `PluginStoreTest`，再用另一账号确认位置、授权和设置互不影响。升级时同时测试旧版本已有同标识包、拒绝授权和旧版宿主不识别新字段的情况。

## 扩展目录与更新

「扩展管理 → 版本管理」按本机记录汇总各来源。[版本判断](../app/src/main/java/com/sh1roko/sdjupocket/ui/screen/PluginReleasePlan.kt)复用目录的安装限制。当前安装是否被隔离、所选渠道能否升级、上个包能否回滚分别判断。目录展示的安全下限与撤回版本跨渠道合并，升级候选仍只取所选渠道。索引变更比较按 ID 与渠道配对，忽略逐包签名和更新时间的变化。重新签发目录仍要核对来源、序号、有效期与历史安全记录。

发布者可在[独立 SDK](https://github.com/sh1roko516/SDJUPocket-SDK) 0.9.0 或更新版本中运行 `python sdk/sdplugin preflight dist/index.json --host-api 7 --previous history/index.json --json`。首次发布省略 `--previous`。签名目录可加 `--fingerprint` 和通过独立渠道核对的当前发布者公钥指纹。检查 `compatible`、`policyChanged` 与 `previousBlocked`，同时复核授权变化。签名只验证所用公钥对应的发布者，未指定指纹时还需独立确认来源。

[官方组件仓库](https://github.com/sh1roko516/SDJUPocket-Components)还提供 `python -B tools/release.py plan --json`，供签名前比较渠道、已有版本和随应用提供的恢复包。首次发行后，指定 `--previous` 并传入上次发布的签名索引。预演、签后预检和手机导入是三个独立检查点。离线工具无法确认用户手机上是否还保有可回滚的文件。应用构建继续使用锁定的 SDK 输入，不依赖同级工作分支。

官方组件和社区插件使用相同的 SDK、API、清单、包格式、权限、存储与渲染流程。签名只用于确认来源，不能增加插件的能力。社区发布者可以用[同一份工具](https://github.com/sh1roko516/SDJUPocket-SDK/blob/62d3268290e1e9bd12adb0d3873ea37ca438b81c/sdk/catalog/README.md)生成免签 JSON，也可用自己的密钥签名。目录身份、应用正式签名和 CI 签名分别管理。扩展包仅允许现有声明式协议，不能加载 JVM、原生库或脚本。

| 入口 | 确认来源的方法 | 升级与恢复 |
| --- | --- | --- |
| 官方组件 | [宿主固定的发布公钥指纹](../app/src/main/java/com/sh1roko/sdjupocket/extensions/OfficialCatalog.kt) | 预览期只接受同一发布身份。不能解绑，启动时可用同一版已校验副本修复一次文件损坏 |
| 社区插件 | 签名可选。已签名目录保留指纹与轮换链，免签目录只校验包和索引的一致性 | 最多 8 个社区目录。移除或换走该来源的插件并处理未知隔离项后可单独解绑。解绑会清除该目录的序号与历史撤回信息 |
| 本地安装 | 无目录信任，按用户选定的文件摘要确认 | 只接受同来源标识的新版本。旧版本已隔离的安装不会因本次取消前缀限制而自动恢复。移除后可重新安装 |

[PluginStore](../app/src/main/java/com/sh1roko/sdjupocket/extensions/PluginStore.kt) 按校园账号保存一个官方目录和最多 8 个社区目录。导入或安装时由用户选择来源，预览和提交分别校验索引、制品与适用的签名。提交前检查账号、状态快照、递增序号、版本、摘要、权限与有效期。退出文件选择或发生重建时不把目录安装降级为手动安装。更新渠道与跳过版本互不影响。

[PluginDirectory](../app/src/main/java/com/sh1roko/sdjupocket/extensions/PluginDirectory.kt) 由宿主分配稳定编号。0 保留给官方，1 继续使用旧的 `catalog-v1.bin`、校验和安装指针，2 至 8 各有独立文件、校验范围和指针标记。解绑后只复用空位，其他来源不重新编号。损坏的记录仍占用原编号。添加和更新时都拒绝重复的规范地址、同名同签名身份（包括轮换历史）以及同名免签离线目录。用户可以从不同在线地址添加同名免签目录，设置按绑定和包摘要隔离。

插件 ID 在同一账号中只有一份安装。更新和跳过提醒始终从该安装的目录与渠道计算。另一个社区目录提供同 ID 的包时，[PluginReleasePlan](../app/src/main/java/com/sh1roko/sdjupocket/ui/screen/PluginReleasePlan.kt) 单列「可换源」，不计入升级。用户确认后，`InstallFromCatalog` 同时携带目标目录、原目录编号与当前摘要，提交前复查来源和状态，按新安装写入单一指针。允许目标版本号相同或较低，仍检查目标索引、权限、最低安全版本及撤回。切换后不沿用原来源授权、启用状态、设置和回滚包。两边文件摘要相同时复用校验通过的已有包，取消或提交失败不能删除原指针引用的文件。来源损坏时禁止直接切换。

[CatalogRemote](../app/src/main/java/com/sh1roko/sdjupocket/extensions/catalog/CatalogRemote.kt) 只在用户操作时下载。独立客户端不携带校园会话、Cookie 或自定义授权头，限制索引 256 KiB、单包 4 MiB。主机名和解析结果均经检查。仅为固定 GitHub 下载域名接受 VPN 的合成地址，仍核对 HTTPS 证书。社区用户可输入公开 HTTPS 索引直链，包与索引同目录，拒绝重定向。

[OfficialReleases](../app/src/main/java/com/sh1roko/sdjupocket/extensions/catalog/OfficialReleases.kt) 从官方组件仓 `releases/latest/download/index.json` 发现新版。序号从 3 起，下载包固定到已验签的 `catalog-<序号>`，避免检查和安装之间产生版本混用。仅允许固定仓库的发行标签与对应仓库编号的 GitHub 制品地址跳转，不持久化临时下载链接。只有首次请求直接返回 404 才尝试 `preview-v1` 的序号 1–2，旧序号的包沿用预览地址。验签失败、过期或下载中断不触发回退。

[BundledOfficial](../app/src/main/java/com/sh1roko/sdjupocket/extensions/BundledOfficial.kt) 固定 APK 中目录与课业速览 0.1.1 的摘要，核对官方签名、版本和包内容。只有这份内置副本可在原索引过期后离线安装。网络和文件导入照常检查有效期。显式恢复保留较新目录及其撤回记录，拒绝已撤回、已下架或与同序号目录冲突的内置版。恢复会清除授权、停用组件，避免把已替换的新版当作旧版回滚目标。源码、复现样本和发行流程见[组件指南](../sdk/components/README.md)。

索引地址由用户选定，索引内容不能更改它。免签目录的续订必须沿用首次导入的在线地址或离线途径。已签名目录不能直接降级为免签。免签来源按绑定和文件摘要隔离设置，撤销绑定、更换安装包后不会自动带入私人备忘。相同索引再次检查时提示已是最新，同序号内容变化或更早序号会被拒绝。

普通下架保留已安装的安全版本。新索引撤回不安全的版本后，当前版本与回滚候选均须复核，不能退回已撤回的包。过期只阻止新安装和升级。升级与回滚清空授权并停用。切换账号或撤权后拒绝交付旧的读取结果。安装文件、授权及目录不随模板、应用备份转移。

内置组件的开关影响整台设备上的所有账号。扩展管理里的「暂停全部扩展」只作用于当前账号下三种安装来源，可保留授权。用户进入详情页可单独撤权、停用、回滚和移除，工作区保留位置。新的组件接入步骤见[官方组件预览](../sdk/components/README.md)。

## 本地提醒

- `automation/ReminderEngine` 是纯 Kotlin 求值器，按毫秒时刻与所选学校的时区求值。按账号、发生实例和规则去重，持久化最少量的执行游标。没有账户身份、时间回拨或缓存不完整时不投递。真实通知只包含固定提示和打开目标。
- `ReminderSources` 读取本地课程、明确待交的近期作业摘要、当前房间电量。引入来源时必须定义时效、撤权与停用语义，禁止从提醒入口发起登录或刷新。试算使用相同数据，不能改动游标或通知。
- `ReminderReceipts` 只在实际投递成功后跟踪回执。若中途切校、停用模块或数据更新使检查失效，先验证原账号仍有效，再保存已投递记录、当天配额消耗和已发送的低电量提醒对应的状态。不得用失效结果覆盖下次检查时间。预览不产生回执，正常批次只写一次。通知投递与文件替换由两个系统完成，进程在两者之间被终止时无法保证只投递一次。
- `ReminderCoordinator` 串行化保存、恢复与检查。每次规则保存和业务变动都触发本地重算。闹钟为单个非精确唤醒信号，进程重启或系统时间变化时重算，系统不保证准时到达。提醒设置自个性化备份 v11 起可选，旧档不改变规则，恢复的规则一律禁用。

### 定时自动化

1. `Routine` 是校园账号内的定时规则。稳定 UUID 用于更新、删除和按日去重。重复日遵循 ISO 星期编号。`RoutineClock` 用当前校区时区换算，夏令时缺口顺延至首个有效时刻，重叠取第一次。到点后允许 60 分钟内补查，窗口在校区午夜结束。新建、启用和恢复暂停也按这个窗口判断。
2. `ReminderSettings.dueSources` 只为已到点且数据模块可用的规则增加读取。与基础提醒取并集，每种数据读一次。所有条件模式下缺少必要模块，或任一模式下已无可用模块，停止该条唤醒。试算单独读取草稿需要的来源，只返回当前条件结果和下个计划时刻。
3. `RoutineEngine` 区分满足、不满足和未知。今天只看尚未开始的课，明天第一节使用课程的 `slot == 1`。跨学期时区分缺少明天的课表和明天确实没课。作业采用确定截止时间、仍待交且不足 24 小时的记录。低电量条件比较当前房间的有效剩余度数，不消费基础提醒的跌破事件。
4. 通知目标按条件显示顺序选择第一项命中，后续按原条件和原事项核对。仅记录动作不使用系统通知。两者都使用 `ReminderWake` 的同一个非精确闹钟。每条在每个校园日执行至多一次，成功通知通过 `ReminderReceipts` 处理提交中断。再次启动、编辑规则和切校均保留同一账号的当日执行时间。通知发送失败时窗口内至少间隔五分钟重试。
5. `ReminderCodec` 在有自动化时写配置和本机状态 schema 2。原校加密个性化备份 v18 要求包含定时自动化，沿用工作区编解码器，提醒设置上限 4 KiB。恢复关闭所有规则，执行时间、最近结果和通知回执留在原设备。删除最后一条自动化后回退原格式。跨校格式 v13、v14 不携带提醒。

修改后运行 `RoutineEngineTest`、`RoutineDraftTest`、`ReminderSourcesTest`、`ReminderStoreTest` 与 `BackupCodecTest`，核对无通知权限、时区变化、执行期间切校、关闭模块、重复检查、恢复和格式降级。
