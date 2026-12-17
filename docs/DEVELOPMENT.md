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
- 课表由 `ScheduleRepository` 经 `JwglClient` 与 `ScheduleParser` 获取与解析，先用当前账号的内存或 SQLite 缓存渲染，再更新网络数据。`ScheduleModels.kt` 中的 `Semester` 和节次配置影响星期、周次和跨节次布局。目前 `firstMonday` 为 2026-09-14，学期长度为 18 周，跨学期维护时需核对学校校历和历史缓存。表头与网格共用 `Semester.datesOf(week)` 的七个日期，无课日也保留整列。
- 教务接口按学期返回数据。整学期的原始响应保留在 SQLite，`ScheduleIndex` 在仓库线程按日期建立索引并共享重复课程信息。概览只展开当天，课表只为当前周和前后各一周创建网格。切周不会访问网络或数据库，首尾周只准备真实存在的相邻页。
- 点击课表顶部周次打开教学日历。日历按月展示学期内的教学周，只计算日期，不展开课程。跨月的同一周在两个月份均可选，整行对应同一个课表页。选中后直接定位目标周，普通返回保留原周次。仅在今天属于本学期时显示「回到本周」。
- 从底栏进入课表时，`LocalTabSettled` 标识标签转场是否完成。转场内优先绘制可见周，转场结束后再分帧准备相邻两周。若用户立即横滑或从日历跳转，目标周直接参与布局，预取范围仍限三周。
- 普通拖动和松手后的惯性滑动共用原来的三周，`isScrollInProgress` 变为 false 后再补齐相邻页。连续跨页时优先覆盖屏幕上可见的两周。回归时检查反向拖回、快速连续切换、周次按钮、跨多周回到本周、学期首尾、跨年、连堂和刷新后的内容。
- 开启卡片模糊时，`ScheduleBackdrop` 在整个视口复用一层模糊壁纸，`CourseBlur` 按周裁剪到有课的区域。修改行列尺寸、间距或圆角时同步检查遮罩。用高对比度壁纸核对空格、跨节次和左右滑动中的背景位置。
- `DadaRepository` 使用门户会话读取付款码，`DadaViewModel` 管理轮询与失效，`DadaCodeScreen` 在可见且已恢复时启用屏幕常亮与亮度增强。修改任何轮询或页面生命周期时，验证离开、后台恢复和请求失败后旧码的状态。

### 学习通

- 在「学习 → 账号」打开学习通官方登录页。WebView 提供登录界面，应用通过课程读取验证会话并关联当前校园账号。登录 WebView 的缩放和滚动适配集中在 `StudyAccountScreen`。
- `StudyWebClient` 分别读取课程目录、作业和考试，限定读取时的 HTTPS 主机及重定向。课程目录用来补齐列表中的课程名。作业或考试解析失败可以与另一部分独立显示。
- `StudyWebParser` 识别作业的状态、真实截止时间及可用的倒计时。倒计时推算的日期标注「预计截止」。已提交、已截止、缺少截止与倒计时的条目从待交视图剔除。考试读取网页已有的标题、课程、时间和状态。
- 列表当前只保留在登录周期内的内存状态。已连接账号启动后仍需重新读取列表，网络失败时可保留本次进程内上一次成功结果。底部按钮优先启动学习通 Android 应用，失败时尝试打开官方网页版。

### 校园卡与宿舍用电

- 校园卡由 `CardRepository`、`EpayCardDataSource` 和 `EpaySession` 访问学校一卡通，经 aTrust 建立会话。每次刷新取余额和最前面两页流水；历史流水由 `CardHistoryBackfill` 在后台逐页补全，全部保存在 `card_tx`，消费统计以本机保存的全部流水为准。流水列表按本周、上周、本月、上月、全部切换（`CardRange`），条数多时分批显示。
- 流水按时间倒序分页。每页入库后记录下一页，旧版缺少页码的进度会重新核对。若前两页全是新交易，旧流水前面可能存在缺口，从第三页继续补录。短页表示结束，连续返回同一整页时暂停并保留重试位置。
- 宿舍用电的读取入口是 `ElectricityRepository`。概览和独立详情可先读当前账号与房间的缓存。远端优先使用可用的电费接口会话，失败或不可用时回落 epay，最终仍可显示同一账号与房间的本地记录。微信查看为独立回落入口。
- 用电首屏查询最近三个月，`ElecHistoryBackfill` 使用同次查询核验的房间和凭据，逐月向前补到 2026 年 9 月。空列表表示空月，缺失列表或请求失败时保留断点。换房、退出或取消任务后，未写入的月份留到下次重试。趋势图按 14 天、8 周或 6 个月显示，余额曲线按校园时区的自然日筛选，缺失日期不会用更早的读数补足。
- `RuntimeApkImporter` 和 `ElectricityRuntime` 界定用户自备组件的导入与生命周期。`ElectricityLoginViewModel` 管理扫码、等待、取消和清除会话，取得电费凭据后通过校园账号核对再关联。配置页与查询页分开，退出用电登录与移除运行时是两个操作。
- M12 已在 Android 15 模拟器完成导入、扫码、查电量和冷启动刷新。用户也在 MEIZU 20（Android 16、arm64）验证了运行时导入和电量查询。普通 Release 包通过构建，Release 页内登录、升级回滚、双账号和双房间并发、真实历史流水对照与 24／48／72 小时会话状态仍待补测。详情见 [M12 实施与审阅记录](M12-REVIEW.md)。

### 同账号备份与合并

- `BackupScreen` 位于更多页的「账号与应用」。使用系统创建、打开文档的选择器，只访问用户指定的文件。密码仅保留在当前页面和本次任务中，进程重建后需重新输入。文件名不含姓名、学号。
- `BackupRepository` 在进入页面时记录校园登录名和会话代次。导出通过本机账号主键筛选数据。导入先验证文件、登录名与课表结构，再按本机账号重新关联所有记录。事务开始前和提交前均检查任务及会话。成功后失效内存课表并重建会话范围的页面模型。
- `BackupCodec` 的 v1 文件以 `SDJUPKT` 和单字节版本开头，后续为随机盐、随机 IV 与带认证标签的密文。使用 PBKDF2-HMAC-SHA256（60 万次，16 字节盐）派生 AES-256 密钥，GCM 使用 12 字节 IV 和 128 位标签。文件头作为附加认证数据。单文件上限 16 MiB、10 万行、128 个学期，单份课表上限 1 MiB。字段顺序与学习通端点顺序均属于格式的一部分。格式调整须增加版本并保留旧文件回归测试。
- `BackupDatabase` 在一次 SQLite 事务内合并四张表。交易按流水号、余额按日期保留本地记录。用电按房间与日期补齐未知用量或缺失余额，零值有效。课表按学期比较原始采集时间。房间号只在本地为空且备份中有对应读数时补入。同步进度、校园密码、支付码、用电令牌及运行时不在手动备份内。
- 学习通登录状态需要在两端分别勾选。仅迁移当前已关联的学习通读接口会话。本机已关联时保留原状态。恢复的会话以独立 Android Keystore 密钥加密，绑定校园登录名，限 `StudyWebClient` 的四个固定 HTTPS 地址使用。不会写回全局 WebView。登录状态与房间设置在 SQLite 提交后应用，若进程在此时中断，可重新导入。退出学习通或校园账号时清除恢复的会话。学习通的在线有效性仍由服务端决定。

### 外观与导航

- `SettingsStore` / `SettingsViewModel` 管理系统、浅色、深色模式、壁纸不透明度与顶底栏开关。`WallpaperStore` 在本机读取用户选图并处理 EXIF、尺寸和写入失败，使用 `noBackupFilesDir` 中的 `AtomicFile`。
- 冷启动时，`MainActivity` 在后台读取壁纸和莫奈种子色，等两者就绪后再显示首帧。裁剪时同步更新 `wallpaper_palette`，缓存放在壁纸旁的非备份目录。旧版升级、文件变更或缓存失效时自动重新取色，清除壁纸会一并移除缓存。回归时检查首次升级、再次冷启动、重新裁剪、恢复默认和手动主题色。
- 选图后先进入 `WallpaperCropDialog`：双指缩放、拖动，在与窗口同比例的裁剪框里圈定要用的区域，确认后才解码该区域并设为壁纸（`WallpaperCropGeometry` 只负责几何计算）。原图另存一份，之后可以不重新选图直接「调整区域」；旧版本设置的壁纸没有原图，需要重新选一次。
- `WallpaperSurface` 绘制应用根背景。`BlurredBar` 将不透明的磨砂壁纸与会淡出的页面内容分开采样：滚进栏下的文字先散开，再往屏幕边缘淡出，壁纸仍保留。屏幕边缘镜像取样，避免磨砂层因读到透明像素而漏字。分界线只有一个物理像素，默认配色下随明暗换白线或黑线，自定义主题用主题色。
- `MainScreen` 让顶栏和底栏各自在「模糊」「悬浮」里二选一，两者共用一个液态玻璃开关。悬浮顶栏（`FloatingTopBar`）和悬浮底栏共用 `FloatingBarSurface`，用合并后的壁纸和页面内容采样。不支持运行时着色器的设备使用降级样式。详情页通过 `InkScaffold` 和 `PageContent` 将栏所需的边距放进滚动容器，让文字能滚进墨水层；底部没有主页面的标签。地图仍保留完整可操作的视口，登录页和登录 WebView 不使用墨水层。
- 点按底栏切换标签，水平拖动页面不会切换标签。标题与内容均使用 280 毫秒的水平转场。内容通过 `graphicsLayer` 平移，避免逐帧重新摆放整页。悬浮底栏单独记录手指目标位置，点击和拖动均以触点确定选中页。快速连续点击时确认最后一次选择生效，系统返回预览仍由手势控制。课表仍可横滑切周。达达码只在选中且处于前台时显示二维码及维持高亮。
- 「更多 → 登录信息」与学习、用电右上角复用账号组件。子页各自管理返回，切换账号页不应触发用电读数加载。
- 预测性返回默认开启。通过 `NavigationBackHandler` 读取系统进度，上一页的准备与手势采样分开执行。详情页预览上一级，其他主标签预览概览，概览本身交给系统处理。参考 MiuixPredictiveBack 的 56 dp 位移、90% 缩放和 82 dp 轴心边距。无进度事件时保留普通返回。验收时应观察松手前的页面位移，并检查滑回起点后仍停留在原页。
- 左右边缘交给系统，不申请手势排除区。拖动期间只按系统进度绘制，进度不超过 1.5% 时位移为零。超过阈值后将进度重新映射为 0 到 1 的 `p`，用二次减速曲线 `p × (2 - p)` 驱动位移和缩放。停留不会自动推进预览，松手后才播放取消或退出动画。
- 在 `MainActivity` 中随明暗主题设置窗口背景。魅族 20（Android 16）冷启动对照测试中，仅保留清单主题背景时，虚拟触摸屏滑动可能只收到开始和结束事件。在窗口挂载后设置背景可恢复连续进度。
- 验收时用 `adb shell dumpsys window` 检查 `mSystemGestureExclusion`。从左右边缘慢拖、停留、回拉取消，再次拖动并松手返回。覆盖双开关同时开启、关闭预测性返回、首次冷启动和明暗切换。分别记录 `adb shell input swipe`、支持时的 Android 虚拟触摸屏（`uinput`）和手指实测结果，普通 ADB 注入可能掩盖缺少进度事件的问题。
- 横移返回默认关闭。参考 [KernelSU 管理器](https://github.com/tiann/KernelSU/blob/main/manager/app/src/main/java/me/weishu/kernelsu/ui/MainActivity.kt) 的选项，使用 `miuix-nav` 的 `navSwipeDismiss` 处理方向、子控件竞争和松手判定。仅最内层详情响应，PIN 流程仍由安全页管理。回归时检查左右边缘、短滑取消、连续两次返回、课表切周和滑块调整。

### 校园地图

- 「更多 → 生活服务 → 校园地图」使用学校可视化位置服务公开提供的室外 GeoJSON 和地点数据。临港、闵行分别对应地图 1、2。首次打开地图页时并行准备两个校区，底图和地点位置分别原子写入 `noBackupFilesDir/campus-maps/`，供后续离线使用。[学校位置服务](https://gis.sdju.edu.cn/cmipsh5/#/)
- `CampusMapStore` 通过独立的无账号请求下载地图与地点。地点缓存只记录名称、坐标和图标类别。`CampusMapCanvas` 在本机绘制道路、建筑、地物、树列、球场和地点符号。进入页面后使用前台位置权限和设备方向传感器更新标记，离开页面或转入后台时停止监听。实际位置与朝向保存在页面内存。
- 地图按视口裁掉不可见的地物，树木按固定网格随缩放抽样，单次绘制最多 160 棵。定位标记独立绘制，朝向变化无需重绘底图。右下角的定位按钮回到当前标记，定位在另一校区时会先切换校区。

## 4. 持久化与配置边界

`AppDatabase` 当前为 `sdjupocket.db` v4。v3 升至 v4 无需变更表结构。用电历史的补录和查询起点为 2026 年 9 月 1 日，升级时保留此前已有的本地读数。缓存键与读取条件应同时核对，业务查询只按自身键取数据。

| 表 | 关键字段或唯一键 | 用途 |
| --- | --- | --- |
| `account` | `studentNo` | 将校园账号映射到内部 `accountId` |
| `course_cache` | `accountId + term` | 课表原始 JSON 与采集时间，v2 新增 |
| `elec_reading` | `accountId + roomId + date` | 房间每日用量和余额，v3 允许余额为 `null` |
| `card_tx` | `accountId + txId` | 消费、充值等流水防重 |
| `balance_snapshot` | `accountId + date` | 校园卡日余额快照 |

用电与课表的缓存采集时间和当前时间含义不同。`0` 表示服务确实提供了零值，`null` 或缺失值表示该项未知。用电和流水的历史补全进度（是否取完、连续出错次数）保存在 `sdjupocket_history_sync`，按校园账号隔离，用电再按房间隔离；它不参与备份，换机后补全从头再走一遍，重复数据由唯一键吞掉。SQLite 缓存的备份行为以实际 XML 和 Android 平台规则为准，数据库当前没有被规则显式排除。已通过备份规则排除校园和相关服务会话、加密凭据、调试会话日志以及学习通 WebView 目录。导入运行时与壁纸位于应用的不备份目录。 [传统备份规则](../app/src/main/res/xml/backup_rules.xml) · [云备份与换机规则](../app/src/main/res/xml/data_extraction_rules.xml)

## 5. 验证和构建产物

```bash
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease
```

PowerShell 用 `.\gradlew.bat` 运行同样的任务。单测报告在 `app/build/reports/tests/testDebugUnitTest/`，Lint 报告在 `app/build/reports/lint-results-debug.html`。Release 启用 R8 和资源压缩，默认生成 `app/build/outputs/apk/release/app-release-unsigned.apk`。有授权的发布者在本机或 CI 使用独立签名配置，再验证实际待发产物。

日常开发在本地完成验证后，按改动范围逐次提交并推送。Android CI 在推送后自动运行，默认无需查询或等待其进度。成功后可从该次运行的 **Artifacts → SDJUPocket-APKs** 下载 Debug APK 和未签名的 Release APK。 [工作流配置](../.github/workflows/android-ci.yml)

| 改动 | 建议覆盖 |
| --- | --- |
| 登录与会话 | 正常登录、凭据或会话失效、退出后旧请求返回、一个账号退出后换另一个账号，观察状态和缓存归属 |
| 概览与课表 | 冷启动缓存、断网、跨周与跨节次、各卡片刷新失败、离开详情返回原标签 |
| 达达码 | 前台轮询、离开页面恢复亮度、后台恢复，以及失效或刷新失败时旧码消失 |
| 宿舍用电 | 两个房间切换、并发刷新、零值和缺失值、离线重开、导入失败恢复及分别退出授权和移除组件；趋势图和日历往前翻到最早的数据、缺数据的日子、补全中途断网或令牌过期后继续 |
| 备份与导出 | 用两个模拟账号和两个房间导出，逐一测试密码错误、改动密文、账号不符、退出、提交前中断和重复导入。检查零余额、未知用量、新旧课表、学习通未勾选及已有登录的保留行为 |
| 学习通 | 横竖屏登录、授权切换、会话过期、无课程或考试、缺字段、长课程名、临期边界和两个排序方式 |
| 校园卡 | 空流水、充值、退款或异常金额、重复刷新、账号隔离及离线余额快照；五个时间范围、全部流水滚动加载、补全中途断网后继续 |
| 外观与组件 | 浅色、深色、无壁纸、壁纸不透明度 0% 和非零值、低版本降级、悬浮顶栏与悬浮底栏各自的模糊/悬浮组合及液态玻璃开关、手势返回和大字体；磨砂顶栏内外壁纸亮度一致；壁纸裁剪的缩放、拖动、横竖图、带旋转信息的照片和取消 |

### 校园卡本地查询

概览用 `idx_card_account_time` 统计当天消费，在详情页才计算各时段汇总与前五名商户。流水明细按时间、主键倒序并使用 SQL `LIMIT`，区间合计和总数覆盖完整区间。修改 `CardTx.isSpend()` 或充值口径时同步检查 `AppDatabase.cardStats`、`cardPage` 和 `CardTotals`。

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

在 MEIZU 20（Android 16）上比较 `302b65e` 和本轮改动。使用独立包名的 Release 测试包，保留方法名以辅助调用栈采样，关闭联网。系统动画倍率保持 1.5 倍，模拟账号有 3 项作业和每周 14 个课程块。两组均启用悬浮液态玻璃底栏，第二组额外使用本地壁纸和 68% 不透明度的模糊卡片。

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
- 根导航保留当前主页面及其底栏，详情稳定后不放置主页面，返回时复用布局。只有根导航启用保留模式，切换底栏时仍卸载离开的标签。玻璃高光在同一个主页面共享一份倾斜状态，关闭玻璃时不创建监听。代价是详情打开期间仍保留一份主页面组合和启用中的玻璃监听，应用进入后台仍由生命周期管理。
- 首次进入仍有新页面的组合、文字测量与绘制开销。课表还会在入场结束后准备相邻周。底栏切换和正向进入未观察到一致改善。测试过外观分组懒加载与日历节点简化，前者增加了首次进入开销，后者收益不稳定，均未保留。
- 回归覆盖从更多进入外观、备份及返回，课表打开教学日历、选择新周和回到本周。隐藏层不应接收点击、暴露无障碍节点或抢占系统返回。预测性返回还需检查真实手势的取消、提交以及带壁纸时的裁剪。

常见定位顺序为确认设备和变体，确认入口、账号及房间归属，再检查页面状态、缓存时间和服务错误分类。遇到请求失败，优先用脱敏的状态和最小模拟样本复现。`tools/recon/` 和 M 系列文档适合阅读历史背景，实际接口与验收状态以对应客户端、已提交测试和专项记录为准。
