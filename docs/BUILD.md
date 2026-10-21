# 口袋电机 · 构建说明（M0）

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

### 已知限制 / 未决

- compileSdk 被迫为 37（需求原为 36），根因是 Miuix 0.9.x 的 aar-metadata。
- `android.newDsl=false` 是临时兼容方案，AGP 10 会移除；升级时要迁移到 AGP 内置 Kotlin。
- 未做 release 签名配置；release 构建默认未签名。
- 底栏图标为手绘几何图形，后续可替换为设计稿图标。
