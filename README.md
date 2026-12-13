<p align="center">
  <img src="docs/previews/app-icon.png" width="96" height="96" alt="口袋电机应用图标">
</p>

<h1 align="center">口袋电机 · SDJUPocket</h1>

<p align="center">面向上海电机学院学生的非官方 Android 校园服务客户端</p>

<p align="center">今日课表、待交作业、校园付款码和宿舍电量，打开一个 App 就能查看。</p>

<p align="center">
  <a href="https://github.com/sh1roko516/SDJUPocket/releases/latest"><img src="https://img.shields.io/badge/Release-v0.1.1-90263C?style=flat-square" alt="Release v0.1.1"></a>
  <a href="#开始使用"><img src="https://img.shields.io/badge/Android-8.0%2B-3D755D?style=flat-square&amp;logo=android&amp;logoColor=white" alt="Android 8.0 及以上"></a>
  <a href="https://github.com/sh1roko516/SDJUPocket/actions/workflows/android-ci.yml"><img src="https://img.shields.io/badge/Build-Android%20CI-416986?style=flat-square&amp;logo=githubactions&amp;logoColor=white" alt="Android CI 构建"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-MIT-787774?style=flat-square" alt="MIT License"></a>
  <a href="https://github.com/sh1roko516/SDJUPocket/stargazers"><img src="https://img.shields.io/badge/GitHub-Star-A8711D?style=flat-square&amp;logo=github&amp;logoColor=white" alt="在 GitHub 上 Star 项目"></a>
</p>

<p align="center">
  <strong><a href="https://github.com/sh1roko516/SDJUPocket/releases/latest">下载 APK</a></strong>
  · <a href="#主要功能">主要功能</a>
  · <a href="#开发与贡献">开发与贡献</a>
</p>

## 开始使用

1. 在 [GitHub Releases](https://github.com/sh1roko516/SDJUPocket/releases/latest) 的 **Assets** 中下载 `SDJUPocket-v0.1.1.apk`。最低支持 Android 8.0。
2. 启动应用后，使用校园统一身份认证账号登录，即可使用课表、达达码和校园卡等功能。
3. 在「学习 → 账号」单独登录学习通，即可查看作业与考试。在「更多 → 宿舍用电 → 配置」填写房间号，即可进入对应房间的电量查询。

宿舍用电的页内扫码登录由用户自备的 WeAppDev 运行时提供，安装包不随本应用分发。WeAppDev 1.1.0 测试版（versionCode 110）与 2.0.2（versionCode 202）都可导入：2.0.2 的运行时要求宿主把样本副本放在名字含其包名的自有目录下，导入流程已按此布置，未修改样本字节。1.1.0 实测扫码后授权失败；2.0.2 已在 MEIZU 20（Android 16、arm64）真机上完成导入、微信扫码授权、换取电费令牌与房间电量查询。登录会话由后台任务每 45 分钟续期一次，令牌剩余不足 30 分钟时自动换取新令牌，无需重新扫码；退出账号或移除运行时后停止。部分系统（如 Flyme）会限制第三方后台任务的冷启动，可能需要在系统设置中允许本应用自启动/后台运行。已有本地记录仍可查看，也可使用「在微信中查看」。详见 [M12 实施记录](docs/M12-REVIEW.md)。

> 从早期 Debug 测试版迁移到首个 Release 时，两者的签名不同。请先保留所需数据，再卸载测试版并安装 Release。

## 主要功能

| 功能 | 可以做什么 |
| --- | --- |
| **概览** | 一屏查看今日课表、最近截止的作业与待交数、宿舍电量和校园卡余额 |
| **学习** | 查看学习通待交作业和考试。作业可按课程或紧急度排序，24 小时内截止会突出倒计时 |
| **课表** | 按周浏览课程、节次和教室，左右滑动切换周次；周六、周日没课时自动收起这两列 |
| **达达码** | 展示校园卡付款码，支持手动和自动刷新 |
| **宿舍用电** | 查看剩余电量、用电趋势、每日用电日历和余额变化。已导入的微信登录会话在后台定时自动续期，电费令牌临近过期时静默换取新令牌；历史数据保存在本机，最早可回看至 2026 年 9 月 1 日 |
| **校园卡** | 查看余额，按本周、上周、本月、上月或全部查看消费流水，以及消费统计和常消费商户；流水全部保存在本机 |
| **校园地图** | 查看临港、闵行两校区的室外底图与地点，支持离线浏览、实时定位与回到当前位置 |
| **外观设置** | 调节深浅色、主题色、壁纸不透明度、卡片背景模糊与不透明度；顶栏和底栏可分别选墨水模糊或悬浮样式，悬浮栏支持液态玻璃；自选壁纸时可缩放、拖动裁剪 |

## 界面预览

| 更多与校园服务 | 外观设置 |
| :---: | :---: |
| <img src="docs/previews/more.png" width="224" alt="更多页，展示宿舍用电、校园卡和设置的入口"> | <img src="docs/previews/appearance.png" width="224" alt="外观页，展示配色、壁纸与导航栏选项"> |

## 数据与隐私

- 校园账号凭据经 Android Keystore 保护后保存在本机，学习通使用独立的网页登录会话。
- 可在「更多 → 安全」设置 PIN 锁和生物识别。业务缓存按账号隔离，用电记录进一步按房间隔离。
- 数据来自学校的统一认证、教务、融合门户、一卡通和电费服务，以及学习通。实际课表、账单与作业状态以各服务为准。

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
