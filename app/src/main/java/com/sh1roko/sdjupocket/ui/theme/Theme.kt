package com.sh1roko.sdjupocket.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import com.sh1roko.sdjupocket.data.local.SettingsStore
import com.sh1roko.sdjupocket.data.local.ThemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme

/**
 * Miuix 默认配色（蓝色系，#3482FF）。
 * lightColorScheme()/darkColorScheme() 的默认 primary 已是蓝色，这里保留显式常量方便后续统一改色。
 */
private val LightColors = lightColorScheme()
private val DarkColors = darkColorScheme()

/** 当前是否深色（供玻璃/半透明等需要明暗判断的自绘组件使用）。 */
val LocalIsDarkTheme = staticCompositionLocalOf { false }

/**
 * 全局主题包装。
 *
 * 配色方案来自 SettingsStore（跟随系统 / 浅色 / 深色），偏好一变即重组生效，
 * 因此 MainActivity 不需要额外接线，保持原有 SdjupocketTheme 包裹 MainScreen 即可。
 */
@Composable
fun SdjupocketTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val settingsStore = remember(context) { SettingsStore.get(context) }
    val settings by settingsStore.settings.collectAsState()

    val isDark = when (settings.themeMode) {
        ThemeMode.System -> darkTheme
        ThemeMode.Light -> false
        ThemeMode.Dark -> true
    }

    CompositionLocalProvider(LocalIsDarkTheme provides isDark) {
        MiuixTheme(
            colors = if (isDark) DarkColors else LightColors,
            content = content,
        )
    }
}
