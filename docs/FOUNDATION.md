# 模块依赖与宿主接线

[开发手册](DEVELOPMENT.md)介绍项目分工与构建方式。这里记录哪些代码可以相互引用、谁持有账号服务，以及替换实现时要保留的行为。

## 编译依赖

下图只画[工程配置](../settings.gradle.kts)中的直接项目依赖。箭头从调用方指向依赖方，`api` 表示下游也可使用该契约。`build-logic` 是独立的构建逻辑，不随应用分发。

```text
:app               ── implementation ──▶ :adapters:sdju-seats
                   ├─ implementation ──▶ :adapters:sdju-map
                   ├─ implementation ──▶ :adapters:sdju-notice
                   ├─ implementation ──▶ :adapters:sdju-schedule
                   ├─ implementation ──▶ :adapters:sdju-academic
                   ├─ implementation ──▶ :adapters:sdju-card
                   ├─ implementation ──▶ :adapters:sdju-epay
                   ├─ implementation ──▶ :adapters:sdju-electricity
                   ├─ implementation ──▶ :adapters:chaoxing
                   ├─ implementation ──▶ :adapters:taobao
                   ├─ implementation ──▶ :contracts:schedule
                   ├─ implementation ──▶ :contracts:study
                   ├─ implementation ──▶ :contracts:station
                   ├─ implementation ──▶ :contracts:academic
                   ├─ implementation ──▶ :contracts:electricity
                   ├─ implementation ──▶ :contracts:card
                   ├─ implementation ──▶ :contracts:seats
                   ├─ implementation ──▶ :contracts:map
                   ├─ implementation ──▶ :contracts:notice
                   ├─ implementation ──▶ :core:common
                   ├─ implementation ──▶ :core:designsystem
                   ├─ implementation ──▶ :core:network
                   ├─ implementation ──▶ :core:storage
                   ├─ implementation ──▶ :platform:runtime
                   ├─ implementation ──▶ :features:notice
                   ├─ implementation ──▶ :features:study
                   ├─ implementation ──▶ :features:station
                   ├─ implementation ──▶ :features:academic
                   ├─ implementation ──▶ :features:electricity
                   ├─ implementation ──▶ :features:card
                   ├─ implementation ──▶ :features:seats
                   ├─ implementation ──▶ :features:map
                   └─ implementation ──▶ :features:schedule
:adapters:sdju-notice ─ api ───────────▶ :contracts:notice
                   └─ implementation ──▶ :core:common
:adapters:sdju-schedule ─ api ─────────▶ :contracts:schedule
                   └─ implementation ──▶ :core:common
:adapters:sdju-academic ─ api ─────────▶ :contracts:academic
                   └─ implementation ──▶ :core:common
:adapters:sdju-electricity ─ api ──────▶ :contracts:electricity
:adapters:sdju-card ── api ────────────▶ :contracts:card
                   └─ api ─────────────▶ :adapters:sdju-epay
:adapters:sdju-epay ── implementation ─▶ :core:common
:adapters:sdju-seats ─ api ────────────▶ :contracts:seats
:adapters:sdju-map ── api ─────────────▶ :contracts:map
                   └─ implementation ──▶ :core:common
:adapters:chaoxing ── api ─────────────▶ :contracts:study
                   └─ implementation ──▶ :core:common
:adapters:taobao   ── api ─────────────▶ :contracts:station
:features:station  ── api ─────────────▶ :contracts:station
                   └─ api ─────────────▶ :platform:api
:features:study    ── api ─────────────▶ :contracts:study
                   └─ api ─────────────▶ :platform:api
:features:academic ── api ─────────────▶ :contracts:academic
                   └─ api ─────────────▶ :platform:api
:features:electricity ─ api ───────────▶ :contracts:electricity
                   └─ api ─────────────▶ :platform:api
:features:card     ── api ─────────────▶ :contracts:card
                   └─ api ─────────────▶ :platform:api
:features:seats    ── api ─────────────▶ :contracts:seats
                   └─ api ─────────────▶ :platform:api
:features:map      ── api ─────────────▶ :contracts:map
                   └─ api ─────────────▶ :platform:api
:features:schedule ── api ─────────────▶ :contracts:schedule
                   └─ api ─────────────▶ :platform:api
:platform:runtime  ── api ─────────────▶ :platform:api
:features:notice   ── api ─────────────▶ :contracts:notice
                   ├─ api ─────────────▶ :platform:api
                   ├─ implementation ──▶ :core:common
                   └─ implementation ──▶ :core:designsystem
```

课表、学习通、教务、驿站、用电、校园卡、资讯、座位预约和校园地图各有一个纯 JVM 契约。能力键与注册逻辑在对应的 `:features:*` 工程。资讯服务与 Compose 阅读页同属一个 Android 库，其余服务都是 JVM 工程。[`:adapters:sdju-notice`](DEVELOPMENT.md#上海电机学院数据适配器) 实现学校资讯解析。`:adapters:sdju-schedule` 负责课表取数月份、校历和旧缓存。`:adapters:sdju-academic` 负责考试、成绩和培养方案的教务查询与解析。`:adapters:sdju-electricity` 校验房间和抄表记录。`:adapters:sdju-card` 使用 `:adapters:sdju-epay` 的交易类型，这一条单向依赖由构建规则单独检查。`:adapters:sdju-seats` 负责空间预约的只读请求和解析，`:adapters:sdju-map` 负责两校区公开地图图层。`:app` 持有凭据、已认证的传输、数据库和应用级页面。`:core:common` 提供跨模块的 JSON 检查和通用组件初始化保护，不持有业务状态。

依赖检查会跟随公开的 `api`。例如，若把 `NoticeCapabilities` 放回 `:contracts:notice`，同时公开 `:platform:api`，学校适配器就会间接引用平台注册表。这样的依赖会被 `:checkModuleBoundaries` 拒绝。下文的内部能力仅用于随应用编译的 Kotlin 实现，用户导入的声明式插件无法直接解析这些接口。

## 课表的来源、服务和使用者

[课表契约](../contracts/schedule/src/main/kotlin/com/sh1roko/sdjupocket/data/model/ScheduleService.kt)只依赖 JVM，保留原 `ScheduleLoadResult` 包名。[课程模块](../features/schedule/src/main/kotlin/com/sh1roko/sdjupocket/features/schedule/ScheduleModule.kt)声明三个版本为 1.0.0 的接口，接收 1.x 提供方。

| 接口 | 谁提供 | 何时使用 |
| --- | --- | --- |
| `campus.schedule.source` | 宿主提供当前账号的 `ScheduleSource` | 按学期读缓存、学期列表和课程规则。只读请求禁止初始化登录、迁移或写库 |
| `campus.schedule.refresh` | 宿主可选提供 `ScheduleRefresh` | 前台打开教务课表、查看需要更新的课程卡或主动刷新时使用。未装配时回读本地，缺缓存时明确报错 |
| `campus.schedule.read` | `official.schedule` 提供 `ScheduleService` | 周课表与概览读学期快照。小组件、提醒与插件摘要使用相同的离线日历和显示规则 |

[ScheduleRegistration](../features/schedule/src/main/kotlin/com/sh1roko/sdjupocket/features/schedule/ScheduleRegistration.kt) 在 Kotlin/JVM 模块中声明课程数据和周视图的稳定标识。[Builtins](../app/src/main/java/com/sh1roko/sdjupocket/modules/Builtins.kt) 将这些声明绑定到 Android 界面与导航，按 `official.schedule.view` 依赖 `official.schedule` 的单一方向解析开关。原有工作区键、图标与别名保持兼容。

| 用户选择 | 读者与入口 |
| --- | --- |
| 数据和页面都开启 | 提供 `official.schedule/day`、`official.schedule.view/week`、教学日历、规则、课表来源，以及打开教学日历和来源的快捷操作。工作区隐藏的入口可临时打开，返回后不改写底栏设置 |
| 仅开启数据 | 今日与明日课程、显示教学周的时钟、课表小组件、上课提醒和分别获授权的下一节课、本周课表按需读取。明确关闭的周视图不通过卡片或快捷方式重新启用 |
| 关闭数据 | 周视图随依赖停用，课程读取和旧编辑器停止工作。普通时钟仍可显示时间。恢复开关后沿用原来的布局与模块偏好 |

[ScheduleHost](../app/src/main/java/com/sh1roko/sdjupocket/di/ScheduleHost.kt) 在首次后台读取时组装服务。同一学校访问期、登录代次和课程数据模块启用周期内共享读者。切换学校、切换账号或停用后再启用时，旧调用无法发布结果，旧网络请求也不会占用新会话的刷新锁。写规则、记住学期和恢复备份由宿主负责。只关闭课表页面时，课程数据仍可用于概览、小组件、提醒和已授权的插件。

[ServiceLocator](../app/src/main/java/com/sh1roko/sdjupocket/di/ServiceLocator.kt) 在 `schools` 中按学校登记一组内置适配器。生产包只登记上海电机学院。资讯和教务通过 `project` 取得各自的接口。课表在同一次学校访问中取得适配器和来源目录，三者共享同一次学校选择。选择学校决定从哪个学校读数据。学生在某学期选择教务、手动、ICS 或表格，只改变该校该学期的课表来源。

| 要保护的数据或操作 | 判断依据 | 切换后行为 |
| --- | --- | --- |
| 课程缓存、来源选择、规则、上次浏览的学期 | 稳定的 `SchoolId` 和账号，课表与规则另按学期键或规则 ID 区分 | 回到原校可继续使用。旧数据库、无校标识的备份和旧偏好只归上海电机学院 |
| 考试、成绩目录、各学期成绩、培养方案 | 学校、账号和记录键。目录与分学期成绩共用恢复计数 | 换校后重建教务读者和窗口，后续恢复只通知对应学校、账号和栏目的观察者 |
| 解析结果、在途刷新、编辑器和文件选择 | 当前登录代次、`Visit` 实例及相应的模块启用期 | 切回同校也产生新实例。延迟返回的结果不能覆盖新数据 |
| 课程窗口和未保存的草稿 | 账号窗口、学校、进程与访问序号，另校验课程来源和修订 | 正常重建保留输入。同进程内在窗口销毁期间换校再切回，旧输入失效 |
| 本地提醒、桌面组件与已授权的课程摘要 | 已捕获的学校访问和账号，发布前再次确认 | 提醒按学校区分同一课次，原校兼容已发送记录。每日额度仍由相同账号共享 |

[ScheduleAdapter](../app/src/main/java/com/sh1roko/sdjupocket/school/ScheduleAdapter.kt) 将离线格式与按需创建的在线来源配对。注册、检查备份和打开本地课表都可以在不申请教务票据的情况下完成。前台按原有规则刷新教务课表时才创建在线来源。新增学校需要独立的认证与格式实现，不能沿用原校凭据。当前只验证了合成的第二来源，应用中尚未提供学校选择器。

[学校课表契约](../contracts/schedule/src/main/kotlin/com/sh1roko/sdjupocket/data/model/SchoolSchedule.kt)把需要认证的在线查询和纯离线解析分开。`SchoolScheduleSource` 只接收目标学期，返回含该学期索引和原始快照的 `SchoolScheduleDocument`。`SchoolScheduleFormat` 负责读缓存和预检备份。两者只提供给随应用编译的实现。

[上海电机学院适配器](../adapters/sdju-schedule/src/main/kotlin/com/sh1roko/sdjupocket/adapters/sdju/schedule/SdjuScheduleSource.kt)按第一学期的 11 月或第二学期的次年 5 月调用宿主提供的按月查询。它从日期和教学周反推实际开学日，过滤相邻学期。`JwglClient` 持有固定服务地址、认证请求头和传输策略。刷新、旧快照与备份采用同一学期判定，备份预检在数据库写锁之外进行。更换内置提供方时，须在 `ServiceLocator` 同时接入新来源与匹配的离线格式。当前版本仅装配一所学校，不允许不同学校共用相同的存储键。

[ScheduleRefreshes](../app/src/main/java/com/sh1roko/sdjupocket/data/repository/ScheduleRefreshes.kt)在同一学校访问期、账号和模块启用周期内共享同一学期的请求。不同学期可并行请求。同一学期切换来源或恢复备份时，旧请求的等待者立即改读当前来源，失效响应不能提交。仅在最后一个等待者离开时取消该请求。会话续期另有独立作用域。教务写入和来源变化分开发出通知，按学期保留最近的变化，避免互相触发网络刷新。概览和课表的测试需覆盖已打开的页面、跨学期的相邻两天以及后台恢复备份。

连续打开概览和周课表时，自动刷新可以复用当前数据模块在 30 秒内成功提交的结果。计时包含设备休眠，最多记录两个学期。主动刷新跳过这项复用，遇到在途请求仍共享同一次查询。取消、失败、切换来源、恢复备份或重新启用模块都不能使旧结果获得新的有效期。

[ScheduleReads](../app/src/main/java/com/sh1roko/sdjupocket/data/repository/ScheduleReads.kt) 为各账号的读者分别复用最近两个学期的来源与教务行，以及一个规则版本。同键的并发请求共享首次读取。并发控制只锁定索引表的查找与替换，查询和解析在锁外执行，异常和缺失的教务行允许下次重读。只读调用可以复用已发布的索引，不能触发旧偏好的迁移。

[ScheduleResponses](../app/src/main/java/com/sh1roko/sdjupocket/data/repository/ScheduleResponses.kt) 在当前学校访问期内最多复用同一账号两个学期的只读索引，键包含完整响应内容。恢复的课表即使与原记录时间相同，也要核对内容。超过 524,288 个 UTF-16 代码单元的快照按需解析，原始响应不进入该索引缓存。规则在读取时单独应用。概览和课表首次展示恢复的数据后，用户可手动刷新。首次打开没有缓存且请求失败时，也应接收同学期其他页面后续写入的结果。

新教务响应以解压后的 UTF-8 字节数为准，上限为 1 MiB，与备份单项一致。旧版偏好中的超限快照只读。SQLite 中超过 512 KiB 的课表行按学校、账号和行号单独读取，单行最多 16 MiB，避免把整行塞进 `CursorWindow`。备份导出时，只对超过单项上限的教务副本尝试精简。适配器必须重新解析并比对学期、教学周和每天的课次。无法完整保留或精简后仍超限时提示用户，不能截断、静默跳过或回写原表。

[提供器目录](../platform/runtime/src/main/kotlin/com/sh1roko/sdjupocket/platform/runtime/ProviderCatalog.kt)保留声明顺序并按稳定 ID 分派。宿主从学校装配中取得[课表提供器](../app/src/main/java/com/sh1roko/sdjupocket/data/repository/ScheduleProviders.kt)，按学校、账号和学期读取教务、手动、ICS 或表格 快照。教务的原始响应和规则表保持原样。`course_cache` 中的 `local.v1:<学期键>` 保存该学期的使用选择、两份本地日历及其规则。手动课表通过新增规则生成课程，ICS 仅保留日期、名称、地点和起止时间。本地来源不触发教务刷新。`ScheduleProjection` 只应用对应来源的规则，即便两份课表的第一周周一相同也不会混用。

[提供器组合](../platform/api/src/main/kotlin/com/sh1roko/sdjupocket/platform/api/ProviderPlan.kt)在平台层共享顺序、短路读取、按键匹配、原始来源保留和区间冲突检测。课表按天合并记录，用电按既有策略尝试小程序和 epay。是否允许切换、哪些记录相同、哪些错误允许回落、权限和缓存归属均由各服务决定。参考[接入方式](DEVELOPMENT.md#注册与组合数据提供器)。

[多来源课表](../app/src/main/java/com/sh1roko/sdjupocket/data/repository/ScheduleComposition.kt)仅计算从最早周一至最晚末周的显示范围，上限 60 周。日常读取只展开请求日期。不同来源先各自应用规则，再按课程名、地点、起止时间匹配。每个来源出现的第 n 条与其他来源的第 n 条匹配，不因同名删掉同一来源的不同课次。时间相交但不同的课程全部保留。合并期间读取者使用 `ScheduleProjection` 或 `rules.entriesOn`，不得直接从合并结果的空日历索引读取课次。只有参与的教务层需要教务规则和联网刷新，七天提醒时限也单独应用于这一层。

手动、ICS 和表格 提供方交出 `ScheduleLoadResult` 后必须保持课表、规则列表和周次集合只读。投影首次使用时按这份结果构建规则索引。日视图、周视图和离线读取者可以并发复用，修改或恢复时创建新结果即可失效。不要把索引按学期键或修订号放到全局缓存，不同账号可能使用相同键和修订号。教务课表与其规则分开保存，每次投影都要用独立读取的对应版本规则。

[LocalSchedulesCodec](../app/src/main/java/com/sh1roko/sdjupocket/data/repository/LocalSchedules.kt) 限制单个学期记录为 1 MiB，每份课表最多 4096 个课次和 4096 条规则。修改时在账号和模块提交锁内核对该行的 `fetchedAt`，整行替换并通知各读取方。备份独立校验本地记录，按学期取较新的完整行，不跨来源合并规则。保留空记录可防止旧备份复活已删除的来源。遇到坏记录必须由用户确认重置，重置仍要校验原版本。

[ScheduleDays](../features/schedule/src/main/kotlin/com/sh1roko/sdjupocket/features/schedule/ScheduleDays.kt) 合并概览所需的日期。只显示明日课程时不查询今天的教务数据。时钟需要教学周时只增加本地日期。分属不同学期的两天可以各用一种来源。显示时核对上海日期、相关学期的来源和教务写入版本，以及当前规则版本。已覆盖当天的本地课表不因无关邻学期的刷新而消失。

`ScheduleService.localWindow` 按上海日期查今天和明天。`localWeek` 依次投影周一到周日，周日需要下一节时还可读取下周一。两个方法均只读，每个学期在一次投影中最多读一次。无缓存、规则不可用和当天无课分别处理。桌面周课表在密集重叠时显示前三门及剩余数量，约束标题、地点和无障碍文字的长度，详情仍保留全部课程。两个接口均供应用内模块使用。

课表使用学校访问对象绑定的校历。名义学期不覆盖当天时，先查允许提前开学的下一学期，再按时间从近到远查询仍可能覆盖该日的历史课表，一旦找到有效教学周便停止。对多个短学期，最多 30 周的本地课表可能延续到第三个学期。每个候选学期在同一周视图中只读一次。提醒忽略未来时间戳，教务缓存满七天后不再用于提醒。小组件可显示进行中的课，外部卡片只显示尚未开始的课名与时间。插件 API 2 的 `schedule.next.read` 由宿主单独授权，插件拿不到 Kotlin 服务对象、教室、教师、备注或原始课表。

[ScheduleHostTest](../app/src/test/java/com/sh1roko/sdjupocket/di/ScheduleHostTest.kt)使用本地 ICS 样例和合成课表，验证可选刷新、切换、失败保留、回退与跨学期。实际文件通过 [IcsImport](../features/schedule/src/main/kotlin/com/sh1roko/sdjupocket/features/schedule/IcsImport.kt) 在 JVM 层解析，覆盖时区转换、每周重复、例外日期和去重。[内置目录](../app/src/main/java/com/sh1roko/sdjupocket/modules/Builtins.kt)登记各账号服务时核对模块 ID、账号作用域和实际提供的接口。

## 页面与数据的独立开关

| 功能 | 数据服务 | 依赖它的页面 | 只停用页面后仍可用 |
| --- | --- | --- | --- |
| [学习通](../features/study/src/main/kotlin/com/sh1roko/sdjupocket/features/study/StudyRegistration.kt) | `official.study` | `official.study.view` | 作业卡、已授权的作业摘要和本地提醒 |
| [驿站](../features/station/src/main/kotlin/com/sh1roko/sdjupocket/features/station/StationRegistration.kt) | `official.station` | `official.station.view` | 用户已开启的概览待取件数 |
| [宿舍用电](../features/electricity/src/main/kotlin/com/sh1roko/sdjupocket/features/electricity/ElectricityRegistration.kt) | `official.electricity` | `official.electricity.view` | 概览电量、桌面小组件、低电量提醒和后台续期 |
| [校园卡](../features/card/src/main/kotlin/com/sh1roko/sdjupocket/features/card/CardRegistration.kt) | `official.card` | `official.card.view` | 概览余额、消费统计和达达码 |
| 达达码 | `official.card` | `official.card.payment` | 校园卡详情、流水和概览余额 |
| [座位预约](../features/seats/src/main/kotlin/com/sh1roko/sdjupocket/features/seats/SeatRegistration.kt) | `official.seats` | `official.seats.view` | 数据服务仍可按需调用，学校预约表单随页面停用 |
| [校园地图](../features/map/src/main/kotlin/com/sh1roko/sdjupocket/features/map/MapRegistration.kt) | `official.map` | `official.map.view` | 保留已保存的底图和地点，地图定位随页面停用 |

开关控制内置功能的生命周期。目录只声明能力、依赖与入口，打开目录无需创建网页或查询账号。页面的所有者可以变，已有工作区和快捷方式使用的标识必须保持不变。关闭数据会一并停止依赖它的页面，重新打开数据后仍保留用户之前对页面的选择。学习通、淘宝和微信小程序的账号管理入口由宿主持有。

### 超星只读来源

[ChaoxingStudyRequests](../adapters/chaoxing/src/main/kotlin/com/sh1roko/sdjupocket/adapters/chaoxing/ChaoxingStudyRequests.kt) 选择课程、作业和考试的读取入口并解析网页。宿主接受指定入口，处理登录、跳转和传输。由插件单独触发的读取通过 [StudyReadPermit](../app/src/main/java/com/sh1roko/sdjupocket/data/session/StudyReadPermit.kt) 核对调用授权，后续请求、备用考试页、续登和提醒落盘都检查当前有效性。

[StudyBindings](../app/src/main/java/com/sh1roko/sdjupocket/modules/StudyBindings.kt) 按使用者创建学习模型。底栏、概览和插件读取同一绑定代次，切号时停止展示上一次的结果。[AssignmentPresentation](../features/study/src/main/kotlin/com/sh1roko/sdjupocket/features/study/AssignmentPresentation.kt) 把作业列表和最近几项摘要分开计算，概览无需构造完整的排序列表。

### 驿站只共享件数

1. [StationBindings](../app/src/main/java/com/sh1roko/sdjupocket/modules/StationBindings.kt) 为当前淘宝关联取得 [StationService](../contracts/station/src/main/kotlin/com/sh1roko/sdjupocket/contracts/station/StationService.kt)。宿主提供单调时钟。服务不创建浏览器，不接收身份码、运单号或包裹明细。
2. 进入可见区域 450 毫秒后，[StationCount](../app/src/main/java/com/sh1roko/sdjupocket/ui/screen/station/StationCount.kt) 尝试领取一次查询。只有一个窗口能领取同一份空闲快照。详情需要原始列表，可优先发起新查询，旧结果不能覆盖件数。页面销毁只放弃持有的请求。
3. [淘宝适配器](../adapters/taobao/src/main/kotlin/com/sh1roko/sdjupocket/adapters/taobao/PendingSummary.kt) 约束可发布的摘要。[驿站服务](../features/station/src/main/kotlin/com/sh1roko/sdjupocket/features/station/StationModule.kt) 在内存中保留成功结果 3 分钟、错误提示 30 秒。过期由可见页面处理，空闲时不轮询。
4. 添加包裹成功或结果未确认时，宿主清除件数并递增列表变更序号。其他窗口重新读取待取详情，身份码维持自己的刷新周期。件数到期和普通读取不递增序号。换号或停用数据后旧任务失效。

## 无校园账号时的边界

登录前由宿主提供首次使用和本地模式。`LocalSchedule` 复用课表模型、规则编辑器、日历解析与课程索引，使用设备时区和独立存储。`LocalPluginStore` 复用插件格式和一套独立的安装目录，本地扩展不能申请任何校园读取能力。两条路径都不需要注册学校或登录身份。

只有通过校园认证才能打开账号工作区。起始布局只是首次创建时的界面偏好，不能更改服务开关或授权。恢复备份、考试与成绩、校园卡和宿舍用电由宿主白名单决定登录后的去向，扩展不能借此自动打开付款码。

## 账号服务的装配

[AccountServices](../app/src/main/java/com/sh1roko/sdjupocket/di/AccountServices.kt) 按校园登录代次和模块启用周期惰性创建服务。同一作用域内的页面共享实例。学习通额外跟踪绑定版本，同一校园账号下切换学习通账号或恢复凭据也会淘汰旧实例。停用后再启用会重新装配。入口名称、模块 ID 和接口版本是不同的标识，下面的内部接口均为 `1.0.0`，依赖方接受 `1.x`。

| 账号模块 | 必需输入 | 可选输入 | 输出 |
| --- | --- | --- | --- |
| [official.study](../features/study/src/main/kotlin/com/sh1roko/sdjupocket/features/study/StudyModule.kt) | `campus.study.source` 打开只读查询会话 | `campus.study.reminders` 读写本地截止时间摘要 | [campus.study.read](../contracts/study/src/main/kotlin/com/sh1roko/sdjupocket/contracts/study/StudyService.kt) |
| [official.academic](../features/academic/src/main/kotlin/com/sh1roko/sdjupocket/features/academic/AcademicModule.kt) | `campus.academic.storage` 读取与提交分栏快照 | `campus.academic.source` 查询教务网页 | [campus.academic.read](../contracts/academic/src/main/kotlin/com/sh1roko/sdjupocket/contracts/academic/AcademicService.kt) |
| [official.electricity](../features/electricity/src/main/kotlin/com/sh1roko/sdjupocket/features/electricity/ElectricityModule.kt) | `campus.electricity.local` 读取房间快照，`campus.electricity.source` 打开一次查询 | 无 | [campus.electricity.read](../contracts/electricity/src/main/kotlin/com/sh1roko/sdjupocket/contracts/electricity/ElectricityService.kt) |
| [official.card](../features/card/src/main/kotlin/com/sh1roko/sdjupocket/features/card/CardModule.kt) | `campus.card.ledger` 同步、统计和分页读账 | 无 | [campus.card.read](../contracts/card/src/main/kotlin/com/sh1roko/sdjupocket/contracts/card/CardService.kt) |
| [official.seats](../features/seats/src/main/kotlin/com/sh1roko/sdjupocket/features/seats/SeatModule.kt) | `campus.seats.source` 查询场地、时段、座位与记录 | 无 | [campus.seats.read](../contracts/seats/src/main/kotlin/com/sh1roko/sdjupocket/contracts/seats/SeatService.kt) |
| [official.map](../features/map/src/main/kotlin/com/sh1roko/sdjupocket/features/map/MapModule.kt) | `campus.map.source` 下载并解析校区数据，`campus.map.cache` 读写离线文件 | 无 | [campus.map.read](../contracts/map/src/main/kotlin/com/sh1roko/sdjupocket/contracts/map/CampusMapService.kt) |

### 校园地图和座位预约

- [SeatHost](../app/src/main/java/com/sh1roko/sdjupocket/di/SeatHost.kt) 在一个账号启用周期内共享查询服务。[SdjuSeatSource](../adapters/sdju-seats/src/main/kotlin/com/sh1roko/sdjupocket/data/remote/seat/SdjuSeatSource.kt) 构造学校的只读请求，宿主核对请求路径、认证回调、当前身份和表单目标。`official.seats.booking` 依赖座位预约页。关闭它可以继续查询，不能从应用进入预约与取消表单。
- [MapHost](../app/src/main/java/com/sh1roko/sdjupocket/di/MapHost.kt) 按账号生命周期管理读取任务，公开离线文件可在同一设备复用。[SdjuMapSource](../adapters/sdju-map/src/main/kotlin/com/sh1roko/sdjupocket/adapters/sdju/map/SdjuMapSource.kt) 只接收校区与图层，宿主限制可下载的公开图层和大小，独立网络客户端不携带校园凭据。`official.map.location` 依赖地图页，停用时仍能浏览和保存地图。位置与朝向仅供宿主在前台绘制。
- 学校预约表单和地图定位默认开启。它们都不属于只读服务的能力，启用数据或页面不能绕过用户对这两个开关的单独选择。

### 用电、校园卡与付款码

- 用电的两个输入都要注册。桌面小组件使用 `latest` 和 `recent`，低电量提醒只调 `latest`。宿主的 `LocalMeterReadings` 从本机数据库读取当前房间。仅在概览或详情调用 `load` 时，来源才会打开对应房间的查询，联网、存储和续期由宿主处理。[SdjuMeter](../adapters/sdju-electricity/src/main/kotlin/com/sh1roko/sdjupocket/adapters/sdju/electricity/SdjuMeter.kt) 检查抄表月份，同一天取最后一次抄表。`ElectricityReader` 汇总实际用电日和预计可用天数。
- 校园卡由 `CardRepository` 提供 `CardLedger`。[SdjuCardSource](../adapters/sdju-card/src/main/kotlin/com/sh1roko/sdjupocket/adapters/sdju/card/SdjuCardSource.kt) 通过宿主提供的余额、流水回调读取一卡通，负责交易字段转换。`CardQueries` 合并同时发起的在线同步，再分别读取概览统计或详情数据。分页游标只在原账本内使用。
- [BalanceBindings](../app/src/main/java/com/sh1roko/sdjupocket/modules/BalanceBindings.kt) 将两种概览卡分别绑定到数据模块。停用页面时，摘要仍可更新，移除跳转。停用宿舍用电数据还会取消后台续期和网络恢复监听。微信小程序授权仍可在登录信息中管理。
- 达达码与校园卡详情分别依赖校园卡数据。付款码、亮度调整、消费通知和二维码样式留在宿主。达达码需要时可以独立续期当前账号的小程序授权。关闭达达码不影响校园卡同步，关闭校园卡数据会使旧付款操作失效。两种账号服务都不向声明式插件公开。

### 学习通

- [StudyHost](../app/src/main/java/com/sh1roko/sdjupocket/di/StudyHost.kt) 只在前台需要时创建网页客户端。作业和课程目录并行读取，考试使用目录中的课程名。作业和考试哪栏先返回就先显示哪栏，课程名可以稍后补齐。后台提醒仅读取本地摘要，缺少提醒存储时作业和考试仍可用。
- 同一轮读取最多尝试一次重新授权。需用户处理的登录结果会暂停自动尝试，网络波动或页面结构变化保留重试机会。密码、网页登录和会话落盘属于宿主。[StudyAccountAccess](../app/src/main/java/com/sh1roko/sdjupocket/data/session/StudyAccountAccess.kt) 负责提交时的归属检查与手动网页登录互斥。关闭网页后等 Cookie 清理结束再交接。
- 在 [StudyHostTest](../app/src/test/java/com/sh1roko/sdjupocket/di/StudyHostTest.kt) 中可以直接替换 `StudySource` 或省略 `StudyReminderStore`，无需构造 Android WebView。

### 教务查询

从概览上的两张「考试安排」卡片可以追到同一个读取过程。

1. [AcademicRegistration](../features/academic/src/main/kotlin/com/sh1roko/sdjupocket/features/academic/AcademicRegistration.kt) 声明账号阅读服务、两项页面及快捷动作、两个摘要键和各自打开的页面。它属于纯 JVM 模块，不引用 Android。目录枚举不解析账号服务。
2. [AcademicBindings](../app/src/main/java/com/sh1roko/sdjupocket/modules/AcademicBindings.kt) 把声明映射到旧版路由、图标和 `OverviewItem`。[SummaryContent](../app/src/main/java/com/sh1roko/sdjupocket/modules/SummaryContent.kt) 在当前窗口绑定一次栏目，列表里的两个实例各自传入座位号、展示场次等设置。退出动画可以继续画上一次的状态，不再从已停用的模块取模型。
3. [AcademicColumn](../app/src/main/java/com/sh1roko/sdjupocket/ui/viewmodel/AcademicColumn.kt) 管理该窗口的栏目状态。内置卡、详情和获准的考试投影可以共用它。另一个窗口有自己的状态，同一次学校访问、同一账号会话和模块启用期内可合并并发的读盘和联网请求。进入考试详情不预取成绩，切换到成绩栏才读取。
4. [AcademicReader.load](../contracts/academic/src/main/kotlin/com/sh1roko/sdjupocket/contracts/academic/AcademicService.kt) 先在调用方协程交付本地快照，再更新在线数据。发起窗口离开时，仍有效的等待者可以接续尚未完成的请求。若写入已完成，等待者直接复用结果。`cached()` 可以共享读盘，不需要等在线操作完成。

账号、来源和恢复分别在以下位置检查。

- [AcademicSessions](../app/src/main/java/com/sh1roko/sdjupocket/di/AcademicHost.kt) 通过 `AccountServices` 共享当前学校、账号和启用周期下的教务服务。`AcademicBinding` 把读者与同一学校的恢复计数配对。模型工厂也要保留创建窗口时的三项标识，延迟执行时先核对，防止旧窗口在切校后取得新学校的读者。
- `AcademicAdapter` 的工厂只在授权的在线查询开始时执行。没有工厂时可读该校的本地记录，不回退到其他学校。新增学校时，和课表、资讯一起登记本校的适配器。成绩目录最多包含 128 个学期，编号不能重复，每个编号为 1 至 20 位 ASCII 数字。适配器在交付结果前检查编号，避免无效数据进入屏幕和内存快照。
- [AcademicAccount](../app/src/main/java/com/sh1roko/sdjupocket/data/session/AcademicAccount.kt) 在提交时依次校验账号、模块和学校访问，再进入数据库。即便切回同一学校，前一次访问的请求也不能提交。切换时为卡片、详情和已授权的插件摘要重新绑定读者，页面的展开状态和滚动位置也按访问区分。
- [SdjuAcademicSource](../adapters/sdju-academic/src/main/kotlin/com/sh1roko/sdjupocket/adapters/sdju/academic/SdjuAcademicSource.kt) 第一次在线查询才打开学校会话。菜单和考试、成绩、培养方案的解析在 JVM 适配器内完成。只有重用的会话失效时允许重新登录一次。宿主的 `JwglWeb` 负责统一认证和逐跳检查，不将账号密码、Cookie、票据或任意网络客户端交给适配器。
- [AcademicLocalStore](../app/src/main/java/com/sh1roko/sdjupocket/data/repository/AcademicLocalStore.kt) 在事务内核对学校访问、账号、启用周期和备份恢复版本。成绩目录与各学期共享一个恢复版本。恢复某栏后，先前的请求无法覆盖该栏，其他栏可继续刷新。部分学期读取失败时沿用已有成绩与原采集时间，成功返回空列表则保留空结果。
- `AcademicReadGuard` 只随本次在线调用传递。适配器拿到会话锁、续登和分学期请求前要确认仍可读取。权限撤回、切换账号或学校、停用或备份恢复都可能让旧请求失效。禁止把检查回调保存在会话对象里。它和栏目对象都不属于外部插件 API。
- [AcademicQueriesTest](../features/academic/src/test/kotlin/com/sh1roko/sdjupocket/features/academic/AcademicQueriesTest.kt) 使用可控的暂停点验证并发、写入与恢复。[AcademicColumnTest](../app/src/test/java/com/sh1roko/sdjupocket/ui/viewmodel/AcademicColumnTest.kt) 覆盖最后一个观察者离开、手动重试和授权变化。
- [AcademicSessionsTest](../app/src/test/java/com/sh1roko/sdjupocket/di/AcademicSessionsTest.kt) 对照多窗口共享、换校、切回原校及旧写入失效。校内登录只接上海电机学院，其他学校用虚构记录测试。
- [AcademicHostTest](../app/src/test/java/com/sh1roko/sdjupocket/di/AcademicHostTest.kt) 展示如何用内存存储替换 SQLite。联网和加密备份仍需单独验证。两个服务均不会向外部插件提供校园凭据、原始页面或任意网络访问。

## 从资讯页面追到账号服务

[NoticeRegistration](../features/notice/src/main/java/com/sh1roko/sdjupocket/features/notice/NoticeRegistration.kt) 把账号阅读服务和资讯入口放在同一处。它随 APK 编译和交付。用户导入的声明式插件沿用原来的清单与权限校验。

| 环节 | 执行者 | 不变量 |
| --- | --- | --- |
| 声明 | [AccountReader 与 ReaderPage](../platform/api/src/main/kotlin/com/sh1roko/sdjupocket/platform/api/NativeContributions.kt) | 校验账号作用域、已声明的服务、页面键与可选动作键。通过类型参数保留图标和内容，不依赖 Android 或 Compose |
| 编排 | [内置目录](../app/src/main/java/com/sh1roko/sdjupocket/modules/Builtins.kt) | `Builtin.Notice` 取用 `NoticeRegistration.inbox`，宿主指定「学校事务」分组和 `Destination.Notices`。更多和内置组件在组合对应行时取图标。枚举目录不访问账号或创建模型 |
| 恢复 | [工作区回归](../app/src/test/java/com/sh1roko/sdjupocket/modules/NoticeRegistrationTest.kt) | 页面 `official.notice/inbox`、设置行 `official.notice/entry.inbox` 和快捷动作 `official.notice/open` 各有用途。旧名称 `Notices` 仍可解析为页面或动作。停用时都不可进入，重新启用后恢复原排序和配置 |
| 退出 | [外链回归](../app/src/test/java/com/sh1roko/sdjupocket/ui/screen/NoticeRouteTest.kt) | 宿主在验证地址之前、发出浏览器请求之前都检查窗口与服务绑定。离开页面立即撤销回调，释放阅读模型则由窗口的模型存储负责 |

1. [ServiceLocator](../app/src/main/java/com/sh1roko/sdjupocket/di/ServiceLocator.kt) 的 `schools` 只登记了上海电机学院。每个 [SchoolSource](../app/src/main/java/com/sh1roko/sdjupocket/school/SchoolSources.kt) 把一个稳定的 `SchoolId` 与一组服务关联，资讯侧取得其中的 [NoticeAdapter](../app/src/main/java/com/sh1roko/sdjupocket/di/NoticeBindings.kt)。目录提供可用栏目及其顺序、名称和地址规则，工厂负责创建对应的公开来源和可选的校内来源。只有上海电机学院的工厂接收本校会话和凭据入口。
2. [MainScreen](../app/src/main/java/com/sh1roko/sdjupocket/ui/screen/MainScreen.kt) 和 [noticeWindow](../app/src/main/java/com/sh1roko/sdjupocket/ui/screen/NoticeRoute.kt) 共享同一个 `NoticeBinding`。它决定模型存储、页面目录、阅读服务和外链策略。`NoticeRegistration.inbox.content` 获取或创建 `NoticeViewModel`。每个模型拥有单独的 [NoticeHost](../app/src/main/java/com/sh1roko/sdjupocket/di/NoticeHost.kt)。首次读取时才解析 [official.notice](../features/notice/src/main/java/com/sh1roko/sdjupocket/features/notice/NoticeModule.kt) 的 `campus.notice.read`。同一登录、模块启用周期和学校访问期间的窗口共享各栏目的快照和互斥锁。释放某一窗口不会影响其他窗口。
3. [能力声明](../features/notice/src/main/java/com/sh1roko/sdjupocket/features/notice/NoticeCapabilities.kt) 要求公开来源 `sdju.notice.public` 和本地索引 `campus.notice.index`，校内来源 `sdju.notice.campus` 可选。读取 [加密标题索引](../app/src/main/java/com/sh1roko/sdjupocket/data/mapping/NoticeIndexAdapter.kt) 不会创建网络客户端。旧数据经 [栏目地址规则](../adapters/sdju-notice/src/main/kotlin/com/sh1roko/sdjupocket/adapters/sdju/notice/SdjuNoticeDirectory.kt) 校验后使用。
4. [学校来源](../adapters/sdju-notice/src/main/kotlin/com/sh1roko/sdjupocket/adapters/sdju/notice/SdjuNoticeSources.kt) 按栏目生成请求，解析列表并清理正文。[NoticeWeb](../app/src/main/java/com/sh1roko/sdjupocket/data/remote/notices/NoticeWeb.kt) 实现 `SdjuNoticeSession`，管理跳转、认证和资源大小。公开栏目列表全程走匿名客户端。用户点开标题后才允许处理学校跳转至受保护的正文。适配器拿到页面正文、移除查询参数的最终地址和延迟读取的附件，不接触密码、Cookie 或认证票据。
5. [AccountLifetime](../app/src/main/java/com/sh1roko/sdjupocket/data/session/AccountLifetime.kt) 切换身份时先使旧代次失效，再取消旧任务。停用后重新启用也会换一组服务。每次切换学校会产生新的 `Visit`，即使切回同一学校也不能继续操作先前的窗口。耗时的编码和加密在锁外完成。最终提交顺序为账号、模块、学校，同时核对请求是否仍然有效。

### 替换公开来源

在 `:app` 的挂起测试中，假设 `directory` 实现 `NoticeDirectory`，`source` 实现 `PublicNoticeSource`，`context` 是隔离测试应用的上下文。可以用同一页面检查另一个已编译的适配器。不要复用其他学校的认证会话。

```kotlin
val accounts = AccountLifetime()
val modules = ModuleStore(ModuleSnapshot(), {})
val adapter = NoticeAdapter(directory) { _, _ -> NoticeProviders({ source }) }
val schools = SchoolSources(SchoolSource(SchoolId("demo"), adapter))
val notices = NoticeBindings(accounts, modules, schools.project { it }, { "sample" }) { it.index(context) }
try {
    NoticeHost(notices.current()).use { window ->
        val section = window.sections.categories.first()
        val first = window.refresh(section).list
        first.items.firstOrNull()?.let { window.article(section, it) }
        if (first.next != null) window.refresh(section, first)
    }
} finally {
    accounts.rotate(accounts.generation) {}
}
```

- **栏目**　[NoticeSections](../contracts/notice/src/main/kotlin/com/sh1roko/sdjupocket/contracts/notice/NoticeDirectory.kt) 允许选择已有栏目、改名和排序。例如 `NoticeSections(NoticeCategory.Week to "本周动态")` 直接显示一个栏目。空菜单、重复栏目和相同的显示名称会在构造时被拒绝。栏目未声明时，入口、外链和宿主读取均不可用。已声明的校内栏目若暂缺在线服务，可读取本校缓存，但不转交给公开来源。
- **来源切换**　可再向 `SchoolSources` 传入其他测试来源，执行 `schools.select(savedVisit, targetId)`，其中 `savedVisit` 在发起切换前从 `schools.state.value` 取得。重复注册同一标识会报错，未知目标和过时的选择事件返回 `false`。选中当前学校不触发重建。`Visit` 只在进程内使用。正式应用未开放切校入口，单一来源的注册不代表已实现多校登录。
- **离线索引**　[NoticeCache](../app/src/main/java/com/sh1roko/sdjupocket/data/local/NoticeCache.kt) 用学校、栏目与账号确定加密记录。原校保留 `栏目/账号` 的键和加密附加数据，其他学校使用 `school/学校标识/栏目/账号`。仅原校允许读取缺少学校字段的旧记录。显式空值、类型错误或学校不符都视为不可用。重新保存时才补齐归属。整份资讯索引仍不参加备份。
- **打开正文**　[NoticeReaderService](../contracts/notice/src/main/kotlin/com/sh1roko/sdjupocket/contracts/notice/NoticeServices.kt) 只接受当前服务在对应栏目发布的标题对象。复制字段、重新构造或直接解码数据库记录均不能作为打开凭据。[阅读进度](../features/notice/src/main/java/com/sh1roko/sdjupocket/features/notice/NoticePosition.kt) 只在本次登录的状态中保存学校、栏目、滚动位置和文章指纹。重建后按学校与栏目校验，从当前列表取得新对象。每次点开使用独立的动画状态。
- **翻页**　传回同一访问和栏目发布的原始快照。新首页或成功保存的新分页会使旧游标失效。遇到 `NoticeListChanged` 时重新读取快照，避免旧窗口覆盖新结果。

追加后超过 500 条时，额外标题只保留在浏览它们的窗口。其他窗口可以读取最后保存的完整分页。写入时若发生取消，下一次访问先核对磁盘中的索引。已知索引未变就恢复原窗口的翻页位置，索引已更新或无法核实时则作废旧游标。

仅启用上海电机学院公开查询时，在 `sdjuNotices` 传入 `campusEnabled = false`。该选项也会阻止阅读器跟随重定向访问受保护站点。参见[双校同门户测试](../app/src/test/java/com/sh1roko/sdjupocket/di/NoticeSchoolsTest.kt)、[宿主测试](../app/src/test/java/com/sh1roko/sdjupocket/di/NoticeHostTest.kt)、[模块集成测试](../app/src/test/java/com/sh1roko/sdjupocket/features/notice/NoticeModuleIntegrationTest.kt) 和 [分页测试](../features/notice/src/test/java/com/sh1roko/sdjupocket/features/notice/NoticeServiceTest.kt)。

## 宿主中保留的全局访问

下表按用途汇总 [应用主包](../app/src/main/java/com/sh1roko/sdjupocket) 中直接引用 [ServiceLocator](../app/src/main/java/com/sh1roko/sdjupocket/di/ServiceLocator.kt) 的文件，省略 `.kt` 后缀。退出条件用于逐处替换全局访问。

| 用途 | 调用处 | 何时可以移除直接引用 |
| --- | --- | --- |
| 进程启动 | `PocketMotorApp` | 应用入口能按进程初始化依赖，且兼容 Provider 先启动 |
| 身份与导航 | `ui/screen/` 下的 `MainScreen`、`MoreScreen`、`account/AccountInfoScreen` | 入口集中提供账号状态与退出操作，退出后释放旧页面模型 |
| 页面模型 | `ui/viewmodel/` 下的 `LoginViewModel`、`OverviewViewModel`、`ScheduleViewModel`、`AcademicViewModel`、`CardViewModel`、`CardSummaryViewModel`、`DadaViewModel`、`StudyViewModel`、`ElectricityViewModel`、`ElectricitySummaryViewModel`、`ElectricityLoginViewModel` | 由模型工厂注入所需仓库或登录接口，保留延迟创建和账号校验 |
| 页面装配 | `NoticeRoute`、`SeatScreen`、`BackupScreen`、`DadaStyleScreen` | 宿主为停用状态的模块说明提供栏目描述，进入其他页面时提供预约客户端、绑定当前账号和设置的备份仓库，或绑定达达码启用周期的样式编辑操作 |
| 驿站会话 | `ui/screen/station/` 下的 `StationScreen`、`StationCount`、`StationDocument`、`AddParcelScreen`、`TaobaoAccountScreen` | 宿主管理淘宝档案和受保护页面，仅件数及其状态进入账号服务，旧页面无法更新或解绑新会话 |
| 用电续期 | `data/runtime/` 下的 `ElectricityRenewalScheduler`、`ElectricityRenewalRunner` | 后台入口可独立获取账号、授权状态和续期操作，换号后丢弃过期结果 |
| 用电凭据 | `data/remote/elec/` 下的 `ElecCredentialProvider`、`ElecCredentialReceiver` | 组件在无页面时也能初始化并访问受限的令牌存取和换票接口 |
| 课程插件 | `di/PluginSchedule` 中的 `nextLocalCourse` | 将受当前账号保护的读取函数直接交由插件展示层使用，保持授权检查和最小展示范围 |
| 本地提醒 | `automation/ReminderCoordinator`、`automation/ReminderSources` | 基础提醒与定时自动化共用调度。按需读取课表、学习通和当前房间的本机快照。执行受账号、学校、模块与数据修订保护 |
| 桌面小组件 | `widget/CampusWidget` | 系统独立唤起时可按当前账号读取本地快照 |

复查时在仓库根目录执行 `rg -l '\bServiceLocator\b' app/src/main core contracts features platform`，排除对象声明，再检查新增调用是否能通过构造参数或宿主回调传入。

## 内置功能与入口

「更多 → 个性化」把管理范围分开。内置组件通过 Gradle 编译并随 APK 更新，开关对本机所有账号生效。扩展管理以当前账号为范围，分别管理官方组件、社区插件和手动安装的声明式包。三类来源在概览和工作区共用展示契约，安装身份、授权和更新边界由宿主控制。详见[扩展目录与更新](DEVELOPMENT.md#扩展目录与更新)。

应用内从「更多 → 个性化 → 内置组件」查看一个功能的依赖、相关入口及任务。停用不会删除历史、账号、卡片设置或系统已放置的小组件。重新启用后按原有顺序恢复。课表页面和课程数据是两项独立能力。只关闭页面仍可查看今日课程与桌面课表，关闭数据则同时暂停依赖页面。手动关闭过的子项不会因父项恢复而被强行开启。

- 在 [内置清单](../app/src/main/java/com/sh1roko/sdjupocket/modules/Builtins.kt) 登记拥有者及稳定 ID。页面、底栏、卡片保留旧枚举作为兼容键，新增原生内容可在声明处绑定 Compose 函数。带参数的教学日历、账号、备份、付款等仍由宿主显式调度。不得从导入文件解析类名或任意 Intent。
- `Builtin.icon` 和 `MoreEntry.icon` 都是延迟调用的图标工厂。入口默认沿用所属模块的图标。若入口语义不同，在登记页面时覆盖，参见[图标对应关系测试](../app/src/test/java/com/sh1roko/sdjupocket/modules/BuiltinIconsTest.kt)。
- 描述符只提供元数据和工厂引用。枚举清单不读取账号、构建 ViewModel 或请求网络。重复 ID、别名冲突、默认次序变化由内置清单测试和编译期校验拦截。普通快捷动作只能解析到已启用的已知页面。
- [模块存储](../app/src/main/java/com/sh1roko/sdjupocket/modules/ModuleStore.kt) 按安装保存手动停用集合。内置模块配置损坏时仅开放内置基础功能。确认操作携带用户预览时的快照，拒绝覆盖其他窗口刚保存的变更。先原子保存，再关闭准入、通知停止、发布可见快照并重新协调微件与续期。
- 异步操作在启动前取得所属模块的激活标识。其他模块变化不使标识失效，先停后启会使旧标识失效。需要写缓存时先取得账号写入许可，再进入模块发布区。仅在最后一步同步写入，网络和解析留在锁外。已登录的界面按模块分配模型，概览各类摘要独立绑定数据模块，停用其中一个不会重建其他摘要。
- [来源选择器](../app/src/main/java/com/sh1roko/sdjupocket/modules/SourceSelection.kt) 以测试课表来源覆盖候选校验、试读、失败保留与缓存隔离。已接入的课表使用同一目录机制，按学期保存原有选择，读取时先检查准入。试读选择器的内存缓存不参与课表持久化。当前没有面向所有能力的通用提供方切换菜单。

## 声明式插件页面

内置模块在构建时链接。外部 `.sdplugin` 文件可提供受限的界面声明和列名映射模板。平台 [DelimitedTable](../platform/runtime/src/main/kotlin/com/sh1roko/sdjupocket/platform/runtime/DelimitedTable.kt) 限制输入并按字段投影。宿主 [TableImport](../app/src/main/java/com/sh1roko/sdjupocket/ui/screen/TableImport.kt) 管理单次文件选择、映射、预览与确认。课表按学期存为独立来源，考试按学校和账号分批存储。两个入口均保留业务自己的时间、重复与来源优先级规则。模板不持有行数据或系统权限。以[课前手册](https://github.com/sh1roko516/SDJUPocket-SDK/tree/62d3268290e1e9bd12adb0d3873ea37ca438b81c/sdk/examples/campus-agenda)为例，数据和跳转经过以下步骤。

1. [PluginCodec](../app/src/main/java/com/sh1roko/sdjupocket/extensions/PluginCodec.kt) 验证 API、权限和引用。它把清单中的 `agenda` 解析成 `community.agenda/page.agenda`，再查找卡片树中的 `openPage`。跨包、嵌套入口和找不到的卡片会使整包校验失败。
2. [PluginSurface](../app/src/main/java/com/sh1roko/sdjupocket/ui/screen/PluginSurface.kt) 按当前账号和安装快照生成入口。首次需要插件时才打开目录，切换标签时保持订阅。安全启动不创建这些入口，仅允许显式管理。
3. [PluginPageScreen](../app/src/main/java/com/sh1roko/sdjupocket/ui/screen/PluginPageScreen.kt) 用页面标识和安装包摘要重新查找声明。宿主提供标题栏、来源、管理入口和返回栈。页面和卡片同属一个插件。调用宿主考试页需有明确按钮和考试授权。
4. [PluginProjections](../app/src/main/java/com/sh1roko/sdjupocket/ui/screen/PluginProjections.kt) 根据实际可见的列表项共享课程读取。课程只用离线窗口。只有跳转按钮的插件卡不触发读取。需要考试摘要的卡片首次可见时才尝试自动更新。仅插件需要的自动读取在最后一个可见使用者离开时取消，再次可见可以接续。显式刷新也覆盖已授权的屏外卡片。两条路径都要核对当前权限。无关插件变化不能触发失败登录重试。内置考试卡按当前工作区启用的内容读取。
5. [PluginSettings](../app/src/main/java/com/sh1roko/sdjupocket/extensions/PluginSettings.kt) 先匹配每张卡片的配置版本、字段和类型，再根据开关或单选保留可见部分。读取、刷新和跳转依据同一份可见内容。宿主校验整个包的所有分支，插件不能动态请求权限或读取用户填入的文本。
6. 工作区 v1 保存卡片和快捷动作的标识。含插件设置时，私有工作区使用 v2，在概览按实例编号、在页面按页面和卡片的完整标识分别保存。选择扩展作为默认课表视图时，私有工作区使用 v3，按页面和安装来源恢复。恢复不匹配时保留偏好，显示内置周课表。使用底栏动作或文件夹时采用 v4，保存入口标识与目标顺序。任一实例含自定义宽度时使用 v5，按实例记录宽度与固定侧。公开模板有自定义宽度时用 v2，否则沿用 v1。两者均不含默认视图选择、底栏动作和文件夹。停用、移除、撤权或隔离时保留配置，停止展示。切换账号会销毁对应界面。恢复备份不包含插件文件、权限或授权状态。

[ReadAccess](../platform/api/src/main/kotlin/com/sh1roko/sdjupocket/platform/api/ReadAccess.kt) 只负责检查指定能力在读取前、返回后和消费时是否有效。用 `restrictedTo` 追加账号绑定、缓存修订或时间条件。平台不解释学校、课程或作业字段。宿主用 [PluginCapability](../app/src/main/java/com/sh1roko/sdjupocket/extensions/PluginCapability.kt) 关联依赖、权限、最低版本和持久化位置，由 `PluginSurface` 把读取限制在当前账号、学校访问期、授权目录和模块启用期内。授权按账号和插件保存。切换学校会让旧读取失效。

[本周课表](../vendor/sdk/examples/week-schedule) 通过独立权限 `schedule.week.read` 显示校区当周的离线数据，和 `schedule.next.read` 互不包含。宿主先按来源和规则合并课次，按天区分无数据、部分可用和当天无课。每个可见页面共享一次周读取，卡片各自记录选中的星期。跨日、切换账号和撤权会让旧课程失效。只读节点不能触发网络请求或改写课表。

[作业便签](../vendor/sdk/examples/assignment-focus)展示了需要登录的只读摘要如何接入。`PluginCodec` 在安装时验证 API 5、`study.assignments` 1.0.0 和 `study.assignments.read`，安装指针的第四位表示作业授权，第五位表示本周课表授权。未使用新能力的旧包保持原有长度和校验值。`PluginProjections` 按可见实例和学习模块启用周期复核授权。卡片首次出现在前台且缺少数据时，宿主调用现有的学习服务。服务可沿用已保存的登录设置进行续期，插件不能指定地址、获取凭据或发起提交。

[PluginAssignment](../app/src/main/java/com/sh1roko/sdjupocket/ui/screen/PluginAssignment.kt)单次遍历当前会话的作业，生成最近一项的显示文字、剩余时间提示和总数。离开前台后停止订阅完整列表，只在转场中保留显示所需的信息。学习通绑定变化会废弃旧摘要，即使校园账号没有变化。进程重启后重新读取，提醒数据没有作业名且仅包含部分截止时间，不能用于恢复作业列表。

外部能力和版本边界以 [SDK 兼容政策](https://github.com/sh1roko516/SDJUPocket-SDK/blob/62d3268290e1e9bd12adb0d3873ea37ca438b81c/sdk/COMPATIBILITY.md) 为准。插件无法替换内置服务，也不能直接解析 `ModuleSnapshot`。
