# M3 接线说明（更多页 / 外观 / 安全 / 设置持久化）

> 本文档由 more-settings 在 M3 阶段产出，记录「代码已就绪、但需要 MainScreen / MainActivity 接线」的部分。
> 除本文档列出的接线外，M3 的所有功能已经在真机验证（截图见 `docs/screenshots/20-*.png ~ 31-*.png`）。

## 0. 已实现且无需接线的部分（已验证）

| 功能 | 位置 | 说明 |
| --- | --- | --- |
| 更多页三栏（生活服务 / 外观 / 账号） | `ui/screen/MoreScreen.kt` | 子页面用内部状态 + BackHandler 切换，不依赖 Navigation |
| 外观页全部开关 | `ui/screen/appearance/AppearanceScreen.kt` | 配置持久化到 SharedPreferences |
| 配色方案真实生效 | `ui/theme/Theme.kt` | `SdjupocketTheme` 内部 collect `SettingsStore`，浅色/深色/跟随系统立即换肤，**MainActivity 无需改动** |
| 安全页 PIN 设置/修改/关闭 | `ui/screen/security/SecurityScreen.kt` + `PinPad.kt` | PBKDF2WithHmacSHA256 + 16 字节随机盐，只存派生值 |
| 生物识别开关 + 测试 | `ui/screen/security/BiometricHelper.kt` | 系统 `android.hardware.biometrics.BiometricPrompt`（API 29+ 检测，API 28+ 可弹窗） |
| 关于页 | `ui/screen/about/AboutScreen.kt` | 版本/仓库/作者/许可/数据来源/免责声明 |
| 登录信息页 | `ui/screen/account/AccountInfoScreen.kt` | 复用 `ServiceLocator.authRepository` + 现有 onLogout |
| 设置存储 | `data/local/SettingsStore.kt` | 进程级单例 + StateFlow，PIN 字段单独存取 |
| 设置 ViewModel | `ui/viewmodel/SettingsViewModel.kt` | 严格 MVVM：页面不直接写 Prefs |
| 液态玻璃 / 悬浮底栏 / 模糊顶栏组件 | `ui/component/Glass.kt`、`FloatingBottomBar.kt`、`AppLockGate.kt` | 待接线（见下） |

Manifest：`USE_BIOMETRIC` 已由 M3 添加；`enableOnBackInvokedCallback="true"` 已由 commit 10711d9 添加。

## 1. MainScreen 接线（悬浮底栏 / 模糊底栏 / 模糊顶栏）

当前 `MainScreen.kt` 的 `HomeScreen` 里：

```kotlin
import androidx.compose.runtime.collectAsState
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sh1roko.sdjupocket.ui.component.FloatingBottomBar
import com.sh1roko.sdjupocket.ui.component.FloatingBottomBarItem
import com.sh1roko.sdjupocket.ui.component.GlassTopBar
import com.sh1roko.sdjupocket.ui.viewmodel.SettingsViewModel
```

`HomeScreen` 开头加：

```kotlin
val settingsViewModel: SettingsViewModel = viewModel()
val settings by settingsViewModel.settings.collectAsState()
```

`Scaffold` 的 `topBar` 改成：

```kotlin
topBar = {
    if (settings.blurTopBar) {
        GlassTopBar(title = stringResource(R.string.app_name), blurred = true)
    } else {
        SmallTopAppBar(title = stringResource(R.string.app_name))
    }
},
```

`Scaffold` 的 `bottomBar` 改成：

```kotlin
bottomBar = {
    val floating = settings.floatingBottomBar
    val glass = settings.liquidGlass
    when {
        floating -> FloatingBottomBar(floating = true, glass = glass) {
            MainTabs.forEachIndexed { index, tab ->
                FloatingBottomBarItem(
                    selected = selectedTab == index,
                    onClick = { selectedTab = index },
                    icon = tab.icon,
                    label = stringResource(tab.labelRes),
                )
            }
        }

        settings.blurBottomBar -> FloatingBottomBar(floating = false, glass = true) {
            MainTabs.forEachIndexed { index, tab ->
                FloatingBottomBarItem(
                    selected = selectedTab == index,
                    onClick = { selectedTab = index },
                    icon = tab.icon,
                    label = stringResource(tab.labelRes),
                )
            }
        }

        else -> NavigationBar {
            MainTabs.forEachIndexed { index, tab ->
                NavigationBarItem(
                    selected = selectedTab == index,
                    onClick = { selectedTab = index },
                    icon = tab.icon,
                    label = stringResource(tab.labelRes),
                )
            }
        }
    }
},
```

> 说明：`FloatingBottomBarItem` 是 React 式的自绘 tab（图标 + 文案），不依赖 Miuix `NavigationBar` 的私有
> composition local，因此可以安全替换。底栏 innerPadding 由 Scaffold 自动处理，现有 `Box` 不用改。

## 2. 「更多」页生活服务入口接线

`MoreScreen` 已经预留两个可选回调（默认 `null` 时使用页内占位骨架）：

```kotlin
MoreScreen(
    onLogout = onLogout,
    onOpenElectricity = onOpenElectricity,   // 已有：跳 ElectricityScreen
    onOpenCard = onOpenCard,                 // 已有：跳 CardScreen
)
```

## 3. 启动解锁（PIN / 生物识别）接线

`MainActivity` 的 setContent 改成（1 行 + import）：

```kotlin
import com.sh1roko.sdjupocket.ui.component.AppLockGate

SdjupocketTheme {
    AppLockGate {
        MainScreen()
    }
}
```

未开启 PIN 时 `AppLockGate` 直接放行，不影响现有流程；开启后启动先验证 PIN，
若同时开启生物识别会自动拉起一次系统生物识别。

## 4. 已知限制

- 「预测性返回手势」开关只持久化偏好；Manifest 的 `enableOnBackInvokedCallback` 是编译期全局开关，
  本轮已全局开启（commit 10711d9），未做运行时按开关切换。
- 真正的「背景模糊」在 Android 上只有 Android 12+ 的 RenderEffect / 部分 ROM 的窗口模糊可用；
  Compose 拿不到窗口背后像素，本轮用「半透明 + 高光描边」模拟液态玻璃，API<31 提高不透明度降级
  （见 `ui/component/Glass.kt` 注释）。若后续追求原生磨砂，可在 API31+ 用 `Window.setBackgroundBlurRadius`
  单独做一个模糊层。
- 生物识别使用系统 `BiometricPrompt`（MainActivity 是 `ComponentActivity`，`androidx.biometric` 需要
  `FragmentActivity`，因此未引入该依赖）。若把 MainActivity 改成 `FragmentActivity`，可平滑切回 androidx.biometric。
