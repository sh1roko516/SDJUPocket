package com.sh1roko.sdjupocket.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.sh1roko.sdjupocket.data.local.CardEffect
import com.sh1roko.sdjupocket.data.local.SettingsStore
import com.sh1roko.sdjupocket.data.local.ThemeColorMode
import com.sh1roko.sdjupocket.data.local.ThemeMode
import com.sh1roko.sdjupocket.ui.component.BackGestures
import com.sh1roko.sdjupocket.ui.component.CardStyle
import com.sh1roko.sdjupocket.ui.component.CardFinish
import com.sh1roko.sdjupocket.ui.component.supportsCardBlur

/**
 * 全局主题包装。
 *
 * 明暗模式、主题色与壁纸的偏好来自 SettingsStore，修改后即时应用。
 */
@Composable
fun SdjupocketTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    onWallpaperApplied: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val settingsStore = remember(context) { SettingsStore.get(context) }
    val settings by settingsStore.settings.collectAsState()
    val appearance by settingsStore.wallpaper.image.collectAsState()
    val wallpaper = appearance?.bitmap
    if (wallpaper != null && onWallpaperApplied != null) {
        androidx.compose.runtime.SideEffect(onWallpaperApplied)
    }

    val isDark = when (settings.themeMode) {
        ThemeMode.System -> darkTheme
        ThemeMode.Light -> false
        ThemeMode.Dark -> true
    }
    val themeSeed = when (settings.themeColorMode) {
        ThemeColorMode.Default -> null
        ThemeColorMode.Manual -> settings.manualThemeColor
        ThemeColorMode.Wallpaper -> appearance?.seed
    }
    val wallpaperPercent = settings.wallpaperOpacityPercent(isDark)
    val wallpaperOpacity = wallpaperPercent / 100f
    val effect = settings.cards.selected
    val tuning = settings.cards.current
    val hasBackdrop = wallpaper != null && wallpaperPercent > 0
    val blurAvailable = supportsCardBlur && hasBackdrop
    val opacity = tuning.resolvedOpacityPercent(wallpaperPercent, effect, blurAvailable) / 100f
    val needsShader = effect.usesBlur && supportsCardBlur && opacity < 1f &&
        (hasBackdrop || effect != CardEffect.Gaussian)
    val cardStyle = CardStyle(
        effect = effect.finish(),
        opacity = opacity,
        blurRadius = if (needsShader) tuning.radiusDp.dp else null,
        strength = tuning.strength / 100f,
    )

    PocketTheme(
        isDark = isDark,
        seed = themeSeed,
        wallpaper = remember(wallpaper) { wallpaper?.asImageBitmap() },
        wallpaperOpacity = wallpaperOpacity,
        cards = cardStyle,
        bars = BarStyle(
            blurTopBar = settings.blurTopBar,
            blurBottomBar = settings.blurBottomBar,
            floatingTopBar = settings.floatingTopBar,
            floatingBottomBar = settings.floatingBottomBar,
            topBarBlurStrength = settings.topBarBlurStrength,
            bottomBarBlurStrength = settings.bottomBarBlurStrength,
            topBarBlurRange = settings.topBarBlurRange,
            bottomBarBlurRange = settings.bottomBarBlurRange,
        ),
        gestures = BackGestures(settings.predictiveBack, settings.swipeBack),
        content = content,
    )
}

internal fun CardEffect.finish() = when (this) {
    CardEffect.None -> CardFinish.None
    CardEffect.Translucent -> CardFinish.Translucent
    CardEffect.Gaussian -> CardFinish.Gaussian
    CardEffect.Frosted -> CardFinish.Frosted
    CardEffect.Liquid -> CardFinish.Liquid
}
