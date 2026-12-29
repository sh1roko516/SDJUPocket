# 贡献指南

欢迎贡献问题复现、文档、测试、界面改进和功能修复。口袋电机是非官方 Android 客户端，设备和服务条件会影响验证结果，提交时说明实际验证环境即可。

## 分支与合并

当前开发线是 `release/v1.0.x`。`release/v0.1.x` 从 v0.1.5 保留，供旧版维护。`main` 用于正式发布。

| 场景 | 来源 → 目标 | 合并方式 |
| --- | --- | --- |
| 新功能、优化、修复及工程改动 | 独立工作分支 → `release/v1.0.x` | Squash and merge，每个 PR 在版本分支保留一个提交 |
| 正式发布 | `release/v1.0.x` → `main` | Create a merge commit，保留每个已合并 PR 的提交 |

一个请求可以在同一工作分支上多次提交和修正。先提交并推送，说明实际变化、本地验证和待验证项。等维护者确认本次改动后再创建 PR，核对目标分支后使用表中对应的合并方式。未完成的独立任务各自从最新版本分支起步，避免相互带入改动。

积累多个 PR 后，收到发布要求再整理版本号、更新日志及 README。发布准备改动也通过独立分支进入版本分支。随后从版本分支向 `main` 提交发布 PR。合并后用 `main` 上该次合并提交构建、签名、打标签并发布 GitHub Release，保留长期版本分支。

## 开始开发

制作声明式组件、维护插件工具或开发学校适配器接口，请先看 [SDJUPocket-SDK](https://github.com/sh1roko516/SDJUPocket-SDK)。修改考试安排、成绩、培养方案、课表、教学日历数据、校务公告、一周安排、校内通知、校园卡流水、宿舍用电、空间预约或校园地图的解析逻辑，请在 [SDJUPocket-Adapter-SDJU](https://github.com/sh1roko516/SDJUPocket-Adapter-SDJU/tree/9ad0d78787e894d25b44a8eaccd20ecd552931a4) 提交，再按[学校适配器同步流程](docs/DEVELOPMENT.md#上海电机学院数据适配器)同步。只开发 Android 应用时，克隆本仓库即可。跨仓变更按[开发手册](docs/DEVELOPMENT.md#声明式-sdk)更新并验证固定版本的输入文件。

1. 克隆仓库，从最新的 `origin/release/v1.0.x` 创建描述目的的分支，例如 `fix/study-deadline`。
2. 参考[开发手册](docs/DEVELOPMENT.md)安装 JDK 21 与 Android SDK，先用 Wrapper 构建 `:app:assembleDebug`。
3. 拿现有测试或可复现步骤确认问题，按[开发规范](docs/DEVELOPMENT-STANDARDS.md)选择代码入口和验证范围。
4. 在专用模拟器或自己有权使用的设备和账号上测试。涉及外部服务时，也可以用合成样本覆盖客户端逻辑，再注明尚待验证的真实场景。

```bash
git fetch origin
git switch --no-track -c fix/study-deadline origin/release/v1.0.x
./gradlew :foundationCheck :app:assembleDebug :app:assembleRelease
git diff --check
```

Windows PowerShell 使用 `.\gradlew.bat`。本机 JDK 路径不同或初次配置 Gradle 时，使用[开发手册中对应系统的命令](docs/DEVELOPMENT.md#1-搭建环境)。

## 报告问题

提供可以复现的最短步骤，并注明以下信息。

- 应用版本或提交号、Debug／Release 变体、Android 版本及设备型号或模拟器架构。
- 涉及的页面入口、网络状态，以及账号、房间或主题是否在操作中切换。
- 预期和实际结果，附已经脱敏的截图或与问题相关的最小日志片段。
- 接口异常可附 HTTP 状态和去标识后的字段结构。登录、授权与付款相关截图需要遮挡二维码、学号、姓名、房间号和余额流水。
- 界面演示优先使用合成数据或空态。截图和接口样本先保存到本地忽略目录，逐张核对后再把可公开的预览放入 `docs/previews/`。

涉及认证、凭据、数据泄露或越权的报告，优先联系维护者私下处理，说明受影响版本、接口范围和可复现条件。公开记录只使用可以共享的结果与修复信息。

## 提交改动

- 每个提交围绕一个可以说明和验证的目的。功能、复现测试和相关文档放在一起；互不依赖的改动可拆成独立提交。
- 每次修改都在 [CHANGELOG.md](CHANGELOG.md) 的「未发布」下记录详细变化，包括触发条件、处理方式、兼容性和验证范围。发布时再按用户可感知的变化合并、精简并移入对应版本。
- 提交信息建议使用 `feat`、`fix`、`refactor`、`style`、`test` 或 `docs`，后面用短句说明实际变化，例如 `fix(study): 过滤已截止的作业`。
- 暂存前检查差异。提交源码、配置与脱敏样本。个人的 `local.properties`、缓存、构建产物、签名材料、外部安装包和真实服务日志留在本机。
- 按改动范围完成本地验证，每次提交后直接推送当前工作分支。工作分支和 PR 不触发 Android CI。合入版本分支后自动构建，Actions 中的 APK 产物保留 3 天。合入 `main` 后自动构建，产物沿用仓库默认保留期。日常开发无需轮询或等待远程 CI。只有明确要求检查 CI 时才查询。
- 打开 PR 时写明入口、影响、已经通过的验证以及仍待验证的设备或服务条件。升级应用、SQLite 表或认证相关改动时，补上相应回归结果。纯文档变更检查链接和命令即可。

```bash
git status --short
git diff --check
git diff --cached --stat
git diff --cached --check
```

提交后推送当前分支。

```bash
git push -u origin HEAD
```

### PR 描述模板

```markdown
## 改动

- 描述页内入口、用户行为或数据规则的变化。

## 验证

- 写明执行的命令和结果。
- 记录设备、系统、构建变体及通过的操作。

## 待验证

- 写明仍需要的账号、设备或服务条件。
```

评审时以复现步骤和代码行为为依据。若改动影响用户已有配置、历史数据或旧版本升级，在描述中给出迁移与失败恢复方式。有不同实现建议时，把讨论集中在用户路径、维护成本和数据正确性。

代码和文档随项目使用 MIT 许可。提交第三方素材、代码或样本时，请确认允许再分发并按要求保留出处。 [LICENSE](LICENSE)
