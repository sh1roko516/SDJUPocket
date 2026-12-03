package com.sh1roko.sdjupocket.ui.theme

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import com.sh1roko.sdjupocket.data.local.SettingsStore
import com.sh1roko.sdjupocket.data.local.ThemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme

// 页面与模糊栏使用同一底色，卡片沿用各主题的容器色。
private val LightColors = lightColorScheme().let { it.copy(background = it.surface) }
private val DarkColors = darkColorScheme().let { it.copy(background = it.surface) }

/** 当前是否深色（供玻璃/半透明等需要明暗判断的自绘组件使用）。 */
val LocalIsDarkTheme = staticCompositionLocalOf { false }
private val LocalWallpaper = staticCompositionLocalOf<ImageBitmap?> { null }
private val LocalWallpaperOpacity = staticCompositionLocalOf { 0f }

@Composable
fun pageBackgroundColor(): Color =
    if (LocalWallpaper.current != null && LocalWallpaperOpacity.current > 0f) Color.Transparent
    else MiuixTheme.colorScheme.background

/** Full-window background, also drawn inside the captured layer when a bar uses a backdrop. */
@Composable
internal fun WallpaperSurface(modifier: Modifier = Modifier) {
    val bitmap = LocalWallpaper.current
    val opacity = LocalWallpaperOpacity.current
    Box(modifier.background(MiuixTheme.colorScheme.background)) {
        if (bitmap != null && opacity > 0f) {
            Image(
                bitmap = bitmap,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                alpha = opacity,
                modifier = Modifier.matchParentSize(),
            )
        }
    }
}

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
    val wallpaper by settingsStore.wallpaper.image.collectAsState()
    LaunchedEffect(settingsStore) { settingsStore.wallpaper.load() }

    val isDark = when (settings.themeMode) {
        ThemeMode.System -> darkTheme
        ThemeMode.Light -> false
        ThemeMode.Dark -> true
    }

    CompositionLocalProvider(
        LocalIsDarkTheme provides isDark,
        LocalWallpaper provides remember(wallpaper) { wallpaper?.asImageBitmap() },
        LocalWallpaperOpacity provides (settings.wallpaperOpacityPercent(isDark) / 100f),
    ) {
        MiuixTheme(colors = if (isDark) DarkColors else LightColors) {
            Box(Modifier.fillMaxSize()) {
                WallpaperSurface(Modifier.matchParentSize())
                content()
            }
        }
    }
}
