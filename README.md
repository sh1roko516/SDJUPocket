<p align="center">
  <img src="docs/previews/app-icon.png" width="96" height="96" alt="口袋电机应用图标">
</p>

<h1 align="center">口袋电机 · SDJUPocket</h1>

<p align="center">面向上海电机学院学生的非官方 Android 校园服务客户端</p>

<p align="center">今日课表、待交作业、校园付款码和宿舍电量，打开一个 App 就能查看。</p>

<p align="center">
  <a href="https://github.com/sh1roko516/SDJUPocket/releases/latest"><img src="https://img.shields.io/badge/Release-v0.1.3-90263C?style=flat-square" alt="Release v0.1.3"></a>
  <a href="#开始使用"><img src="https://img.shields.io/badge/Android-8.0%2B-3D755D?style=flat-square&amp;logo=android&amp;logoColor=white" alt="Android 8.0 及以上"></a>
  <a href="https://github.com/sh1roko516/SDJUPocket/actions/workflows/android-ci.yml"><img src="https://img.shields.io/badge/Build-Android%20CI-416986?style=flat-square&amp;logo=githubactions&amp;logoColor=white" alt="Android CI 构建"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-MIT-787774?style=flat-square" alt="MIT License"></a>
  <a href="https://github.com/sh1roko516/SDJUPocket/stargazers"><img src="https://img.shields.io/badge/GitHub-Star-A8711D?style=flat-square&amp;logo=github&amp;logoColor=white" alt="在 GitHub 上 Star 项目"></a>
</p>

<p align="center">
  <strong><a href="https://github.com/sh1roko516/SDJUPocket/releases/latest">下载 APK</a></strong>
  · <a href="CHANGELOG.md">更新日志</a>
  · <a href="#主要功能">主要功能</a>
  · <a href="#功能截图">功能截图</a>
  · <a href="#备份与恢复">备份与恢复</a>
  · <a href="#开发与贡献">开发与贡献</a>
</p>

<p align="center">
  <a href="https://t.me/SDJUPocketCI">Telegram CI 频道</a> · 获取 CI 构建与正式版更新
  <br>
  <a href="https://t.me/SDJUPocketGroup">Telegram 交流群组</a> · 交流使用体验与反馈问题
</p>

## 开始使用

1. 在 [GitHub Releases](https://github.com/sh1roko516/SDJUPocket/releases/latest) 的 **Assets** 中下载 `SDJUPocket-v0.1.3.apk`。最低支持 Android 8.0。
2. 启动应用后，使用校园统一身份认证账号登录，即可使用课表、达达码和校园卡等功能。
3. 在「更多 → 登录信息」管理学习通、微信小程序和淘宝账号。也可从「学习 → 账号」「宿舍用电 → 配置」或「菜鸟驿站 → 账号」进入。

宿舍用电支持导入用户自备的 WeAppDev APK。协作者已在 MEIZU 20 上验证 2.0.2 的扫码授权和用电查询。1.1.0 测试版可能在扫码后授权失败。后台续期受系统调度和网络影响，登录过期后可以重新扫码。详见 [M12 实施记录](docs/M12-REVIEW.md)。

> 已安装 GitHub 正式版的用户可直接覆盖升级。CI Release、Debug 与正式版共用包名，签名不同，无法互相覆盖。请从 GitHub Releases 下载正式版。卸载会清除本机数据，请先备份。

## 主要功能

| 功能 | 可以做什么 |
| --- | --- |
| **概览** | 时钟、课表、作业、考试安排、宿舍电量、校园卡、待取件数和培养方案进度。进入「更多 → 个性化 → 自定义概览页」可拖动排序、隐藏卡片或恢复默认 |
| **学习** | 查看学习通待交作业和考试，使用账号密码登录后可自动续期。作业可按课程或紧急度排序，24 小时内截止会突出倒计时 |
| **考试与成绩** | 在「更多 → 学校事务」查看教务考试时间、地点、座位和须知，按学期查已公布成绩、绩点和成绩明细 |
| **培养方案** | 在「更多 → 学校事务」查看学分完成进度，按模块展开课程，搜索课程名或代码，核对修读状态与替代认定 |
| **座位预约** | 在「更多 → 学校事务」按日期、时段和区域选图书馆座位，或按场馆选研讨室，在应用内的[学校预约页](https://zwyy.sdju.edu.cn/h5/index.html#/login)核对并提交。可查看当前预约、预约记录和违约记录 |
| **资讯通知** | 在「更多 → 学校事务」切换[校务公告](https://www.sdju.edu.cn/xwgg/list.htm)、[一周安排](https://www.sdju.edu.cn/yzap/list.htm)和[校内通知](https://ehall.sdju.edu.cn/_s2/students_zx/main.psp?title=%E6%A0%A1%E5%86%85%E9%80%9A%E7%9F%A5&siteid=2&columnid=50)。先显示缓存标题，后台更新，点开在线阅读正文和预览周安排 PDF |
| **课表** | 左右滑动切周，点周次打开教学日历，从右上角切换学期或跳转到指定周。点课程查看详情、修改或隐藏，点空格添加自定义课程 |
| **达达码** | 显示付款码和校园卡余额，支持自定义配色、码点、中心图标与透明背景，可在出示时提醒新消费 |
| **宿舍用电** | 查看剩余电量、用电趋势、每日用电日历和余额变化。已导入的微信登录会话在后台定时自动续期，电费令牌临近过期时静默换取新令牌；历史数据保存在本机，最早可回看至 2026 年 9 月 1 日 |
| **校园卡** | 查看余额，按本周、上周、本月、上月或全部查看消费流水，以及消费统计和常消费商户；流水全部保存在本机 |
| **校园地图** | 查看临港、闵行两校区的室外底图与地点，支持离线浏览、实时定位与回到当前位置 |
| **菜鸟驿站** | 登录淘宝后出示取件身份码、查看待取包裹和站点，也可输入运单号搜索并添加本人包裹 |
| **外观设置** | 调节深浅色、主题色、壁纸不透明度、卡片背景模糊与不透明度；顶栏和底栏可分别选墨水模糊或悬浮样式，悬浮栏支持液态玻璃；自选壁纸时可缩放、拖动裁剪。可独立设置预测性返回和横移返回 |
| **备份与导出** | 将同一校园账号的数据导出为加密文件，换机时合并记录并自动查重。支持迁移概览布局、外观设置和壁纸图片，可选带上壁纸原图和学习通账号密码 |

校内通知使用校园统一认证。标题列表按账号和栏目缓存在本机，断网时仍可查看已缓存的标题和日期。正文和附件需要联网，点右上角「原文」可在浏览器中打开学校页面。浏览器可能需要单独登录。

### 课表规则

- **查看下学期课表**　点课表顶部的周次，点教学日历右上角的学期名称，在下拉菜单选择对应学年的第 2 学期，再点想看的那一周。菜单也会列出当前账号已缓存的往年学期。课表会记住选择，点概览的「今日课表」可返回当前学期。各学期的课表缓存和自定义规则分别保存。
- **临时换教室**　点课程 → 编辑本次课程，只填新的地点。整学期都要变更时，选「编辑整门课程」，范围是本学期教务原名相同的所有课次。
- **停课或补课**　点课程 → 仅隐藏这一次。再点补课时段的空格，填写课程信息并勾选教学周。连堂课可调整结束节次。
- **恢复显示**　点课表右上角「规则」，关闭对应开关或删除规则。隐藏的课程也可以在「按课程设置」中找到。

规则同时应用到周课表和概览的今日课表。所有改动保存在本机，刷新时会重新应用，学校教务系统中的记录保持原样。

### 卡片效果

在「更多 → 外观设置 → 卡片效果」选择无、半透明、高斯模糊、毛玻璃或液态玻璃。各效果分别记住参数，可单独恢复默认。毛玻璃可调颗粒感，液态玻璃可调折射强度。模糊和玻璃效果需要 Android 13 及以上，旧系统使用半透明背景。

### 菜鸟驿站

> 用户已实测待取包裹的取件码显示正确，身份码可用于取件。无待取包裹时的空列表也已验证。手动添加运单仍待实测。

在「更多 → 生活服务 → 菜鸟驿站」点右上角「账号」，通过淘宝官方网页登录。核验成功后自动返回驿站。身份码会在停留期间自动更新，包裹列表可单独重试。点「添加包裹」并输入本人运单号，核对后点「搜索并添加」提交给淘宝一次。如果淘宝要求核验收件人，请在官方验证界面完成。

### 达达码使用提示

点「达达码 → 自定义」即可用示例码预览样式。开启透明背景时，深色或复杂壁纸可能影响识别，出示时可临时切回黑白码。图标会自动提高纠错等级。

已登录「微信小程序账户」并核对校园账号后，页面优先显示「电机一卡通」付款码和余额。启用「新消费弹窗」后，仅在前台查询当前码的付款结果。处理中会隐藏二维码，未确认结果时请先核对流水。通知没有明确金额时，弹窗只显示结果。

未登录或小程序取码失败时，自动使用融合门户的「校园卡付款码」。此时提醒来自校园卡流水，可能延迟或包含实体卡消费。在线余额不可用时，已有的本机余额会标注为上次记录。

## 功能截图

以下截图来自开发版的独立离线测试包。演示账号「林小满（示例）」、学号、房间号、课程、作业和账单均为虚构数据。点击图片可查看原图。

| 今日概览 | 学习通作业 | 周课表 |
| :---: | :---: | :---: |
| <a href="docs/previews/overview.png"><img src="docs/previews/overview.png" width="244" alt="今日概览，下一节课、最近截止的作业和剩余电量"></a> | <a href="docs/previews/study.png"><img src="docs/previews/study.png" width="244" alt="学习通作业，三项待交作业，24 小时内截止的倒计时标红"></a> | <a href="docs/previews/schedule.png"><img src="docs/previews/schedule.png" width="244" alt="周课表，一周七天的课程和教室，当天高亮"></a> |

| 教学日历 | 宿舍用电 | 校园卡 |
| :---: | :---: | :---: |
| <a href="docs/previews/calendar.png"><img src="docs/previews/calendar.png" width="244" alt="教学日历，按日期定位教学周"></a> | <a href="docs/previews/electricity.png"><img src="docs/previews/electricity.png" width="244" alt="宿舍用电，剩余电量、近期用电趋势和每日用电日历"></a> | <a href="docs/previews/card.png"><img src="docs/previews/card.png" width="244" alt="校园卡，余额、分时段消费统计和常消费商户"></a> |

| 更多服务 | 外观设置 | 备份与导出 |
| :---: | :---: | :---: |
| <a href="docs/previews/more.png"><img src="docs/previews/more.png" width="244" alt="更多服务，生活服务、外观设置和账号管理入口"></a> | <a href="docs/previews/appearance.png"><img src="docs/previews/appearance.png" width="244" alt="外观设置，配色、主题色、壁纸与卡片选项"></a> | <a href="docs/previews/backup.png"><img src="docs/previews/backup.png" width="244" alt="备份与导出，导出和导入选项，学习通登录状态默认关闭"></a> |

## 备份与恢复

> 从 v0.1.2 起支持备份与恢复。换机前请确认两端都能打开「更多 → 账号与应用 → 备份与导出」。

1. **旧设备**进入「导出备份」，设置 8 至 128 位的独立密码，选择保存位置。请将 `.sdjupocket` 文件与密码分开保管。密码遗失后无法找回。
2. **新设备**先登录同一校园账号，在「导入备份」输入备份密码，点击「选择文件并合并」。完成后查看新增、更新和跳过的条数。账号不匹配或文件校验失败时不会写入记录。
3. **迁移学习通账号密码**需要在导出和导入时分别勾选。新设备已有学习通账号时会保留，否则在下次同步时自动登录。拿到文件和备份密码的人可以读取学习通密码，请勿分享。
4. **个性化设置**默认随备份迁移，包含概览全部卡片的位置与显隐、主题、壁纸不透明度、卡片效果、导航栏、手势、达达码样式、自选图标和消费提醒开关。导入时关闭「恢复个性化设置」即可保留本机配置。PIN 和生物识别设置始终留在设备上。
5. **壁纸图片**单独控制。设置了自定义壁纸时，默认加密保存正在显示的裁剪图。若换机后还想重新裁剪，可开启「同时包含壁纸原图」。原图可能包含裁剪区域外的内容及拍摄位置，默认不导出。关闭「恢复壁纸图片」或导入不含图片的备份时，会保留本机壁纸。
6. **课表规则**自动随账号迁移，包括已停用的规则。重复导入同一条规则时保留较新的版本。

含达达码配置的备份采用 v7，目标设备需支持「自定义达达码」。未包含该配置时，有课表规则用 v6，仅含壁纸附件用 v5，其余用 v4。仍可读取 v2、v3 文件。旧版 v1 文件仍可恢复课表和流水，旧网页登录状态无法转换为密码。

同一笔校园卡交易和同一天的余额快照保留本机记录。宿舍用电按房间和日期补齐缺失值，离线课表和成绩按学期保留较新的版本，考试安排与培养方案分别保留较新的版本。可重复导入同一份文件。记录部分上限为 16 MiB 和 10 万条，壁纸图片和原图另计。校园密码、付款码、用电令牌、微信运行时、淘宝会话和取件信息不随文件迁移。

## 数据与隐私

- 校园和学习通账号凭据经 Android Keystore 保护后保存在本机。在「学习 → 账号」用手机号或超星号和密码登录，过期后会在同步时自动重登。遇到验证码或二次验证时可切换到网页登录。仅网页登录无法自动续期。
- 菜鸟驿站使用单独的 WebView 配置，需系统 WebView 支持多配置隔离。可从「淘宝账号」退出本机会话，退出校园账号也会解除关联。取件码和包裹列表仅在页面使用。
- 可在「更多 → 安全」设置 PIN 锁和生物识别。业务缓存按账号隔离，用电记录进一步按房间隔离。
- 教务考试、成绩与培养方案使用校园统一认证，首次获取需要联网。再次打开先显示本机记录并在后台更新，离线时可查上次保存的结果。
- 数据来自学校的统一认证、教务、融合门户、一卡通和电费服务，以及学习通和淘宝。课表、账单、作业和包裹状态以各服务为准。

## 开发与贡献

应用使用 Kotlin、Jetpack Compose、[Miuix](https://github.com/compose-miuix-ui/miuix) 与 SQLite。分支推送后，[Android CI](https://github.com/sh1roko516/SDJUPocket/actions/workflows/android-ci.yml) 会运行单元测试和 Lint，并构建 Debug 与 Release APK。

| 文档 | 内容 |
| --- | --- |
| [开发手册](docs/DEVELOPMENT.md) | 搭建环境、应用架构、模块入口与本地构建 |
| [开发规范](docs/DEVELOPMENT-STANDARDS.md) | 数据隔离、会话、UI 与交付约定 |
| [贡献指南](CONTRIBUTION.md) | 复现问题、提交变更和 PR 模板 |
| [M12 实施记录](docs/M12-REVIEW.md) | 宿舍用电授权的验证范围与待测场景 |

发现问题可以提交 [GitHub Issue](https://github.com/sh1roko516/SDJUPocket/issues)。附图前请遮盖姓名、学号、付款码和房间号。

## 许可

[MIT License](LICENSE) · © 2026 sh123roko。口袋电机是独立维护的非官方项目。
