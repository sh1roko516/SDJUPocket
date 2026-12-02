# 口袋电机（SDJUPocket）

> 上海电机学院校园服务第三方 Android 客户端 · 非官方

基于 Kotlin + Jetpack Compose + [Miuix](https://github.com/compose-miuix-ui/miuix) 打造，把「一卡通 / 达达码 / 课表 / 宿舍用电 / 校园卡」收进一个 App。

## 宿舍用电页内登录（开发中）

宿舍用电页右上角的「配置」可以选择用户自备的 WeAppDev 1.1.0 测试版 APK，并尝试准备本地登录运行时。支持情况取决于设备和运行时初始化结果。Android 15 模拟器中的测试构建已完成主应用导入、扫码及剩余电量查询，arm64 真机仍需验证。安装包和运行时文件由用户在设备内提供，发布包不包含 WeAppDev。

页内登录还在验证中。现有微信桥接、epay 和本地缓存入口可继续使用，遇到不可用时配置页会显示结果。退出校园账号会使电费凭据失效并尝试清除用电登录会话。

## 功能

| 模块 | 说明 | 数据来源 |
| --- | --- | --- |
| 概览 | 今日课表（含上课进度 / 下一节倒计时）、宿舍剩余电量、校园卡余额与今日消费 | 教务 EAMS / 一卡通 epay |
| 达达码 | 校园卡付款码，60 秒自动刷新，支持手动刷新，页面常亮 + 最高亮度 | 融合门户 mportal |
| 课表 | 周视图网格（周一~周日 × 5 大节次），周切换 + 左右滑动，格内「课程名-教室」 | 教务 EAMS uniapp |
| 宿舍用电 | 剩余电量、用电趋势与余额变化；支持实验性的页内扫码登录和原有微信桥接 | 电费服务 / 一卡通 epay 备用 |
| 校园卡 | 余额、本周/本月/本年/累计消费、常消费商户 Top5 | 一卡通 epay |
| 更多 | 生活服务、外观（配色、模糊顶底栏、悬浮底栏、液态玻璃、预测性返回）、账号（登录信息/安全/关于） | - |

## 截图

| 概览 | 课表 | 达达码 | 更多 |
| --- | --- | --- | --- |
| 概览 | 课表 | 达达码 | 更多 |

| 校园卡 | 宿舍用电（未接入空态） | 外观（深色） | 悬浮底栏 + 液态玻璃 |
| --- | --- | --- | --- |
| 校园卡 | 宿舍用电 | 外观 | 悬浮底栏 |

| 宿舍用电（LSPosed 模块捕获真实数据） | 断网可用（缓存 + 提示） | 登录（Keystore 说明） | 关于 |
| --- | --- | --- | --- |
| 宿舍用电 | 离线 | 登录 | 关于 |

## 技术栈

- Kotlin 2.4.20 / AGP 9.4.1 / Gradle 9.6.1 / JDK 21
- Jetpack Compose（Compose Multiplatform 1.12.0）+ Miuix 0.9.4
- OkHttp + kotlinx.serialization；手写 SQLite（分账号、唯一键去重）
- **会话自动续期**：账号密码用 Android Keystore AES-256/GCM 加密保存在本机，任一会话（门户/教务/一卡通）过期时静默重新登录并重试，不打断使用
- **离线可用**：课表、宿舍电量（`elec_reading`，含每日用电与剩余度数）、校园卡流水/余额快照都按账号落 SQLite（无 TTL）；断网或会话过期时直接展示本地缓存，并在卡片上标注「本地缓存更新于 …」
- PBKDF2WithHmacSHA256 PIN 锁 + 系统 BiometricPrompt
- 图表全部 Compose Canvas 自绘，无第三方图表库

## 构建

```bash
export JAVA_HOME="C:/Program Files/Android/Android Studio/jbr"
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

依赖走阿里云镜像（`maven.aliyun.com`）与 Google Maven；构建坑与版本矩阵见 [docs/BUILD.md](docs/BUILD.md)。

## 数据来源与实现说明

App 不抓取任何私有数据库，全部通过学校对外服务接口访问：

1. **统一身份认证**（authserver.sdju.edu.cn，金智 CAS）：账号密码登录，密码用站点同款非标 RSA 加密；凭据仅保存在本机（Keystore 加密），不上传任何第三方。
2. **融合门户 mportal**：CAS 登录后获取达达码。
3. **教务 EAMS**（jwgl.sdju.edu.cn）：CAS 换取 idToken 后读取课表。
4. **一卡通 epay**（card.sdju.edu.cn，经学校 aTrust 零信任网关）：读取余额与消费流水（已真机验证）。
5. **宿舍电费**：两条通道
   - 一卡通 epay 的 `queryelectricbill`（sysid=1）：对合法房间号（6 位、首位 1、第 2-3 位公寓号、第 4-6 位房间号；留学生公寓前缀 236）返回 `retcode=0`，但部分房间没有 `restElecDegree` 电量字段；
   - 微信小程序「电机一卡通」（appid `wxb6d22f922f37b35a`）→ 卡务中心 → 电费缴纳，其后端是 `/openservice/miniprogram/queryroominfo`（剩余电量）与 `/elecflow/list`（每日用电）；字段由 ProxyPin 抓包确认（见 [docs/API-NOTES-elec.md](docs/API-NOTES-elec.md)），其 `sw-authorization` JWT 只有该小程序的微信登录态能换取，且仅 2 小时有效。
     App 还包含 LSPosed API 102 模块，可以桥接微信中的凭据。宿舍用电配置页另提供基于用户自备 APK 的实验性扫码登录。电费接口与已核对账号的凭据由 App 管理。LSPosed 通道详见 [docs/M9-LSPOSED.md](docs/M9-LSPOSED.md)。

接口契约与逆向过程记录在 [docs/API-NOTES.md](docs/API-NOTES.md) 与 [docs/API-NOTES-atrust.md](docs/API-NOTES-atrust.md)，可复现脚本在 `tools/recon/`。

## 安全与隐私

- 账号密码仅以 Android Keystore 加密形式保存在本机（用于会话过期时自动续期），可随时在「更多 → 登录信息」退出并清除；退出不会删除课表、消费等本地缓存。
- 支持 4 位 PIN（PBKDF2 派生值存储，可修改/关闭）与生物识别。
- 应用不包含统计 SDK、不上传任何行为数据。

## 免责声明

本项目为个人学习用途的非官方客户端，与上海电机学院及各系统供应商无关。接口可能随学校系统升级而变化，使用中产生的任何问题由使用者自行承担。若学校相关方认为不妥，请联系删除。

## 许可

[MIT License](LICENSE) © 2026 sh123roko
