# 兼容范围与维护分工

本页说明版本分支中的候选能力。已发布安装包以对应标签及[更新日志](../CHANGELOG.md)为准。升级遇到问题可先看[安全启动与恢复](RECOVERY.md)。

## 支持矩阵

维护人按职责列出。每次修改由对应模块的提交者准备回归用例，合入者核对风险和恢复路径。

| 对象 | 级别和行为 | 维护职责与回退 | 主要自动用例 |
| --- | --- | --- | --- |
| 首次使用与本地模式 | 有效会话跳过欢迎页。独立设备课表和无权限扩展不随校园备份迁移 | 宿主维护者核对旧工作区、跨窗口登录及不覆盖损坏文件。需要退出本地模式时返回欢迎页 | StartFlowTest、StarterLayoutTest、LocalScheduleTest、LocalPluginStoreTest |
| 校园账号、独立服务和受保护页面 | 宿主专有。锁屏和登录仍受系统与设备密钥约束。切号或重新登录使此前操作失效 | 账号与安全维护者检查会话代次和离线退出。异常时停止相关操作，要求重新验证 | AccountLifetimeTest、ModuleRecoveryTest |
| 学习通页面与数据 | `official.study.view` 可单独停用。沿用 `official.study/home`、`official.study/homework` 和 `homework.due` | 学习模块维护者验证隐藏底栏后作业摘要、提醒与绑定切换。停用数据后隐藏依赖入口 | StudyRegistrationTest、StudyHostTest |
| 驿站页面与数据 | `official.station.view` 管理页面，沿用 `official.station/` 下的 `parcels`、`entry.parcels`、`open` 和 `summary` | 驿站维护者验证停用、恢复、快捷方式与跨窗口查询。旧布局无需迁移，异常页面不能覆盖新关联 | StationRegistrationTest、PendingSummaryTest、StationPageTest |
| 宿舍用电 | `official.electricity.view` 管理页面，保留 `official.electricity/` 下的 `usage`、`entry.usage`、`open`、`balance` 和 `renew` | 用电维护者检查停用页面后仍能读概览、小组件和提醒。停用数据后暂停这些读取与用电后台续期。读数和备份仍按抄表日保存 | BuiltinsTest、DailyElectricityUsageTest、ReminderSourcesTest |
| 校园卡与达达码 | `official.card.view` 与 `official.card.payment` 均依赖 `official.card`。沿用 `official.card/` 下的 `history`、`entry.history`、`open`、`balance`、`pay` 和 `style` | 校园卡维护者核对旧底栏与快捷动作。关闭详情保留摘要和付款码，关闭达达码保留流水和样式。关闭数据一并停用两者，恢复时尊重已单独关闭的选项 | BuiltinsTest、RecentCardSyncTest、CardHistoryVisibilityTest、CardReceiptMonitorTest |
| 座位预约 | `official.seats.view` 沿用 `official.seats/` 下的 `book`、`entry.book` 和 `open`。`official.seats.booking` 控制学校表单 | 预约维护者核对旧入口与只读查询，切换账号或关闭表单后旧浏览器和待完成的授权应失效。不得自动提交或取消 | BuiltinsTest、SeatParserTest、BookingChoicesTest |
| 校园地图 | `official.map.view` 沿用 `official.map/` 下的 `campus`、`entry.campus` 和 `open`。`official.map.location` 独立控制定位 | 地图维护者用两校区旧缓存离线打开，单独损坏地点层时保留底图。检查停用定位、切换权限与进入后台后不再显示旧标记 | BuiltinsTest、CampusMapCoordinatesTest、CampusTreeIndexTest、CampusLocationTest |
| 内置模块与入口 | 保持已存入布局的 ID 可解释。概览和更多始终保留。模块开关按安装保存 | 宿主维护者为改名提供别名，停用时保留数据。配置不可读时先开放基础功能 | BuiltinsTest、ResolutionTest、ModuleRuntimeTest |
| 私有工作区 v1–v5 与公开模板 v1–v2 | 工作区按校园账号保存，有自定义宽度时采用 v5，否则含底栏快捷入口时采用 v4，否则含默认课表视图时采用 v3，其他含插件配置时采用 v2。模板只带布局及内置选项，不安装组件，不包含插件配置或备注。未知组件保留位置。外部非法配置拒绝导入 | 工作区维护者检查上一份可读快照、恢复默认、重试保存。变更字段时迁移旧实例 | WorkspaceCodecTest、WorkspaceStoreTest、WorkspaceRecoveryTest |
| 离线课表数据库 v7 | 按学校、账号和学期保存课程，按学校、账号和规则标识保存修改。v2 起的课程行和 v6 起的规则均迁入原校。保留旧偏好 | 使用旧包写入并覆盖升级，复核两账号、手动、ICS 与表格 来源、原始数据和大行。迁移中断后先重试，避免直接降级打开新库 | [迁移代码](../app/src/main/java/com/sh1roko/sdjupocket/data/local/db/ScheduleTables.kt)、ScheduleArchiveTest |
| 本地考试数据库 v9 | 仅创建分学校、分账号的批次表，原考试与成绩保持原样 | v8 升级、旧版记录、两校同账号、批次启停和大行读取 | ExamTableImportTest |
| 教务缓存数据库 v8 | v5–v7 的考试、目录、成绩与方案归入上海电机学院。保留原始载荷和采集时间，v7 已分校的课表和规则保持不变 | 用旧库逐级或跨版升级，验证失败回滚及重试。核对同账号、同编号的两校数据及恢复通知互不影响 | [迁移代码](../app/src/main/java/com/sh1roko/sdjupocket/data/local/db/AppDatabase.kt)、AcademicSessionsTest |
| 加密备份 v1–v12 | 均归上海电机学院，继续按所选内容输出最低可用版本。[各代字段与限制](../README.md#备份与恢复)。不迁移系统授权、目录信任和插件包 | 数据维护者复核归属、重复导入和更新顺序。无法识别的版本先停止导入，保留原文件 | BackupCodecTest、ScheduleArchiveTest、RestoreReportTest |
| 分校课表备份 v13 | 仅供原校以外的适配器使用，正式包未登记第二所学校。仅允许该校课表、来源选择与规则，不能包含凭据和附件 | 只接受同校同账号，验证在附件处理和数据库合并前拒绝不匹配文件。旧客户端不能读取此格式 | SchoolBackupCodecTest、ScheduleArchiveTest |
| 分校教务备份 v14 | v13 的限定字段加教务记录，可单独导出教务。保留 v13 的学校及附件限制，不扩充旧格式 | 对照同名账号、旧备份、重复恢复、时钟偏差和多份长历史。超限时不得遗漏当前目录已保存的学期。原校按所选内容使用 v1–v12、v15–v19 | SchoolBackupCodecTest、AcademicArchiveTest |
| 原校个性化备份 v15 | 使用 v12 布局，允许包含课表视图选择的私有工作区 v3。恢复不授权，公开模板不携带选择 | 检查旧版文件拒绝混入 v3，校验安装来源和页面，授权失效回到内置周课表 | BackupCodecTest、WorkspacePluginSettingsTest、SchedulePresentationTest |
| 原校个性化备份 v16 | 使用 v12 布局，私有工作区 v4 含底栏动作或文件夹。公开模板仍用 v1，剔除这两种快捷入口 | 核对文件夹顺序、失效目标、旧版备份、工作区复制和重复导入 | WorkspaceNavigationTest、NavigationEntriesTest、BackupCodecTest |
| 原校个性化备份 v17 | 使用 v12 布局，私有工作区 v5 含卡片宽度。模板 v2 只多带宽度，不带私有配置 | 验证非活跃方案及隐藏卡、旧模板、新旧版本错配和重置后回退 | WorkspaceCodecTest、WorkspacePluginSettingsTest、BackupCodecTest |
| 表格来源备份 v20 | 仅含表格时使用，支持原校与其他学校的基础布局 | 旧版拒绝新文件、跨校拒绝、暂停状态、重复导入及提醒默认关闭 | BackupCodecTest |
| 原校个性化备份 v19 | 私有工作区 v6 记录每个内置卡片选定的展示组件与来源，提醒与自动化可选。公开模板剔除展示选择 | 复验隐藏卡、恢复后缺少组件、重新授权、退回内置样式及无此选择时继续使用旧版 | BackupCodecTest、ExamPresentationTest |
| 原校个性化备份 v18 | 工作区与提醒设置 schema 2，必须含 1 至 8 条定时自动化。恢复后全关，执行记录不迁移 | 删除最后一条定时规则后使用原有格式。验证旧档、卡片宽度、图片、非法条件及规则标识冲突 | BackupCodecTest、ReminderStoreTest、RoutineEngineTest |
| 应用内示例与概览快捷操作 | 随身便签、下一节课、作业便签和本周课表分别使用 API 4、2、5 和 6。宿主升级不自动安装或启用示例，工作区格式不变 | 已安装的本地包按整包摘要识别。同标识不同包和目录安装均不会被示例覆盖。移除重装保留卡位，授权需要重新确认 | PluginExampleTest、PluginPlacementTest、PluginStoreTest |
| 本地声明式插件 API 1 | [稳定契约候选](https://github.com/sh1roko516/SDJUPocket-SDK/blob/62d3268290e1e9bd12adb0d3873ea37ca438b81c/sdk/COMPATIBILITY.md)。静态视图和经授权的考试摘要。宿主校验、渲染与导航 | 插件和 SDK 维护者负责双端兼容。可停用、撤权、回滚到可接受的上一版或移除 | Api1StabilityTest、Api1ExamContractTest、SdkCompatibilityTest、PluginStoreTest、PluginRecoveryTest |
| 本地声明式插件 API 2 | 保留 API 1，增加 [下一节课](../vendor/sdk/examples/next-course)。包含此节点的包要求最低 API 2，单独申请 `schedule.next.read` | 仅前台可见且已授权的卡片可使用本地投影。旧版两位授权记录不会自动获得课程权限 | PluginSurfaceTest、SdkCompatibilityTest、PluginStoreTest、[SDK 课程测试](https://github.com/sh1roko516/SDJUPocket-SDK/blob/62d3268290e1e9bd12adb0d3873ea37ca438b81c/sdk/tests/test_api2_course.py) |
| 本地声明式插件 API 3 | 保留 API 1、2。[课前手册](https://github.com/sh1roko516/SDJUPocket-SDK/tree/62d3268290e1e9bd12adb0d3873ea37ca438b81c/sdk/examples/campus-agenda) 演示同包卡片组合、概览入口和动作，页面要求最低 API 3 | 无新权限。页面只复用本包卡片。工作区 v1 保存入口标识，未安装或未授权时隐藏。更新、移除或撤权后旧入口失效 | PluginSurfaceTest、SdkCompatibilityTest、[SDK 页面测试](https://github.com/sh1roko516/SDJUPocket-SDK/blob/62d3268290e1e9bd12adb0d3873ea37ca438b81c/sdk/tests/test_api3_pages.py) |
| 本地声明式插件 API 4 | 保留 API 1 至 3。[学习便签](https://github.com/sh1roko516/SDJUPocket-SDK/tree/62d3268290e1e9bd12adb0d3873ea37ca438b81c/sdk/examples/study-focus) 声明开关、单选和备注。显示条件只影响本卡片，读取和动作仍需授权 | 从同一来源升级时按稳定标识和类型匹配。字段不兼容时暂停该卡片，核对设置或恢复默认值。公开模板排除私有配置 | PluginSettingsTest、PluginCardEditorTest、WorkspacePluginSettingsTest、[SDK 设置测试](https://github.com/sh1roko516/SDJUPocket-SDK/blob/62d3268290e1e9bd12adb0d3873ea37ca438b81c/sdk/tests/test_api4_settings.py) |
| 本地声明式插件 API 8 | 保留 API 1 至 7。可声明 `tableMappings` 列名模板，无需文件访问权限 | 纯模板包、旧版拒绝、重名、字段白名单、空卡片、两类业务 | SdkCompatibilityTest、DelimitedTableTest |
| 本地声明式插件 API 7 | 保留 API 1 至 6。`examSummary` 为独占卡片的根节点，要求单独授权 `academic.exams.summary.read` | 以 v0.1.5 为基准核对考试卡的全部开关组合、状态和点击目标，复验旧授权隔离、换源与撤权回退 | [考试摘要](../app/src/test/java/com/sh1roko/sdjupocket/ui/screen/ExamPresentationTest.kt) · PluginStoreTest |
| 本地声明式插件 API 6 | 保留 API 1 至 5。[本周课表](../vendor/sdk/examples/week-schedule) 使用 `scheduleWeek`，单独声明 `schedule.week.read` | 旧授权不会扩权。升级或回退需重新授权，旧版宿主无法安装 API 6 示例。学校适配器接口仍为 0.2.0 | PluginWeekTest、ScheduleCompositionTest、PluginStoreTest、SdkCompatibilityTest |
| 本地声明式插件 API 5 | 保留 API 1 至 4。[作业便签](../vendor/sdk/examples/assignment-focus) 通过 `nextAssignment` 展示待交作业摘要，单独申请 `study.assignments.read` | 仅宿主在授权后按需同步。旧授权不扩权，切换学习通绑定立即停用旧摘要。旧宿主可继续使用最低 API 和组件均在其支持范围内的原有包 | PluginAssignmentTest、PluginSurfaceTest、PluginStoreTest、CatalogVerifierTest、[SDK 作业测试](https://github.com/sh1roko516/SDJUPocket-SDK/blob/62d3268290e1e9bd12adb0d3873ea37ca438b81c/sdk/tests/test_api5_assignments.py) |
| 扩展目录 | 开发预览。官方固定公钥，社区免签或自签。支持手动 HTTPS 更新与离线导入。旧社区目录原位保留，账号最多绑定 8 个社区目录 | 按来源独立处理渠道、序号和撤回。官方索引仅用同版副本修复。仅社区间显式确认可换源，清除授权与回滚。不得回滚到撤回版本 | CatalogRemoteTest、CatalogVerifierTest、PluginCatalogStoreTest、PluginStoreTest |
| 扩展版本管理 | 继续读取原有目录与安装指针。只比较已绑定来源和所选渠道。SDK 0.10.0 预检支持 API 1–8，学校 ABI 不变 | 续签、跨渠道撤回与最低版本、跳过后恢复、过期离线回滚、同 ID 异来源 | [版本预览](../app/src/test/java/com/sh1roko/sdjupocket/ui/screen/PluginReleasePlanTest.kt) · [目录持久化](../app/src/test/java/com/sh1roko/sdjupocket/extensions/PluginCatalogStoreTest.kt) |
| 本地提醒 | 内置可选，默认关闭。仅对已保存的本地数据试算。送达时间随系统而异 | 提醒维护者核对来源、权限和通知去重。可全局暂停，恢复的规则默认关闭 | [提醒测试](../app/src/test/java/com/sh1roko/sdjupocket/automation) |
| 学校适配器接口 | JVM `adapter-api` 0.2.0，供 Kotlin 学校数据源与应用在编译期对接。版本号独立于声明式插件 API | 先在 SDK 仓库检查接口兼容性，再按[同步流程](DEVELOPMENT.md#声明式-sdk)更新宿主锁定版本。适配器随应用构建，不接受用户上传的可执行代码 | SDK 仓库 `:adapter-api:check`、宿主 `python tools/sdk/sync.py --check` |
| 平台内 Kotlin 接口、绑定和注入 | 内部实现。安装包不能加载第三方 Kotlin/DEX 扩展 | 平台维护者检查模块边界、作用域和启动路径，按[依赖清单](FOUNDATION.md)逐步替换宿主桥接 | foundationCheck、ResolutionTest、ModuleRuntimeTest |

不提供脚本运行、第三方联网、任意动作、在线商店、静默安装、认证或支付替换能力。学校网站、第三方登录和用户自备组件的可用性取决于各自服务。外部开发者从[声明式 SDK](https://github.com/sh1roko516/SDJUPocket-SDK/blob/62d3268290e1e9bd12adb0d3873ea37ca438b81c/sdk/README.md)开始。

## 验证方法

- Android 最低 API 26，目标 API 36。构建目标不代表所有 Android 版本、设备和桌面都完成实机测试。发行前分别记录覆盖安装和全新安装的系统版本、架构及签名渠道。
- 本地执行 `./gradlew :build-logic:validatePlugins :foundationCheck :app:assembleDebug :app:assembleRelease`。在应用仓库根目录用 `python tools/sdk/sync.py --check` 核对已锁定的输入。修改 SDK 时，另在 `SDJUPocket-SDK/sdk/` 下运行 `python sdplugin generate --check` 和 `python -B -m unittest discover -s tests`。旧包、缺权限、未知输入和损坏文件都要有失败路径。
- 使用独立包名和合成数据。旧版写入两个账号、课表规则、历史账目、个性化和壁纸。分别直接覆盖、经过中间版本覆盖、同版重装。强停重开并重复导入，比较日期、账号、主键和数量。另查桌面实际放置、账户锁定和系统通知。
- 测性能时固定设备、刷新率、数据和优化级别，交替冷启。首帧、可交互时间、首切提交、逾期帧和包体分别记录。模拟窗口结果不能代替真机滑动表现。
- 回归若导致跨账号访问、未经授权读取、启动循环、关键数据损坏或无法恢复，暂停发布并隔离受影响能力。修复时保留新格式可读性，补入复现用例，优先提供可覆盖安装的修复版。避免要求用户清数据或降级。
