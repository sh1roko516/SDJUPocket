package com.sh1roko.sdjupocket.ui.theme

import android.graphics.Bitmap
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import com.sh1roko.sdjupocket.ui.component.BackGestures
import com.sh1roko.sdjupocket.ui.component.LocalBackGestures
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.graphics.scale
import com.materialkolor.quantize.QuantizerCelebi
import com.materialkolor.score.Score
import com.sh1roko.sdjupocket.data.local.SettingsStore
import com.sh1roko.sdjupocket.data.local.ThemeColorMode
import com.sh1roko.sdjupocket.data.local.ThemeMode
import com.sh1roko.sdjupocket.ui.component.CardStyle
import com.sh1roko.sdjupocket.ui.component.CardWallpaper
import com.sh1roko.sdjupocket.ui.component.LocalCardStyle
import com.sh1roko.sdjupocket.ui.component.supportsCardBlur
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.Colors
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme
import kotlin.math.roundToInt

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

/** 页面底色 + 居中裁切铺满的壁纸。屏幕上的根背景和画进采样层的副本共用这一份绘制，保证两处像素一致。 */
internal fun DrawScope.drawWallpaperBackground(bitmap: ImageBitmap?, opacity: Float, backgroundColor: Color) {
    drawRect(backgroundColor)
    if (bitmap != null && opacity > 0f) {
        val source = Size(bitmap.width.toFloat(), bitmap.height.toFloat())
        val scale = ContentScale.Crop.computeScaleFactor(source, size)
        val scaledSize = IntSize(
            (source.width * scale.scaleX).roundToInt(),
            (source.height * scale.scaleY).roundToInt(),
        )
        // Crop can produce negative offsets. Clip in local coordinates before a page
        // moves, otherwise the overhang paints over the page revealed underneath.
        clipRect {
            drawImage(
                image = bitmap,
                dstOffset = Alignment.Center.align(scaledSize, IntSize(size.width.roundToInt(), size.height.roundToInt()), layoutDirection),
                dstSize = scaledSize,
                alpha = opacity,
            )
        }
    }
}

/** Full-window background behind every page. */
@Composable
internal fun WallpaperSurface(modifier: Modifier = Modifier) {
    val bitmap = LocalWallpaper.current
    val opacity = LocalWallpaperOpacity.current
    val backgroundColor = MiuixTheme.colorScheme.background
    Box(modifier.drawBehind { drawWallpaperBackground(bitmap, opacity, backgroundColor) })
}

/** 当前主题的壁纸与底色，供需要把同一份背景画进采样层的调用方使用。 */
internal data class WallpaperBackground(
    val bitmap: ImageBitmap?,
    val opacity: Float,
    val backgroundColor: Color,
)

@Composable
internal fun rememberWallpaperBackground(): WallpaperBackground {
    val bitmap = LocalWallpaper.current
    val opacity = LocalWallpaperOpacity.current
    val backgroundColor = MiuixTheme.colorScheme.background
    return remember(bitmap, opacity, backgroundColor) { WallpaperBackground(bitmap, opacity, backgroundColor) }
}

/**
 * 全局主题包装。
 *
 * 明暗模式、主题色与壁纸的偏好来自 SettingsStore，修改后即时应用。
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
    val wallpaperSeed = if (settings.themeColorMode == ThemeColorMode.Wallpaper) {
        // Key the state by the actual bitmap so replacing it never shows the old palette.
        key(wallpaper) {
            produceState<Int?>(null) {
                value = wallpaper?.let { image -> withContext(Dispatchers.Default) { wallpaperSeedColor(image) } }
            }.value
        }
    } else null
    val themeSeed = when (settings.themeColorMode) {
        ThemeColorMode.Default -> null
        ThemeColorMode.Manual -> settings.manualThemeColor
        ThemeColorMode.Wallpaper -> wallpaperSeed
    }
    val wallpaperOpacity = settings.wallpaperOpacityPercent(isDark) / 100f
    val cardBlurRadius = if (settings.blurCards && supportsCardBlur && wallpaper != null && wallpaperOpacity > 0f) {
        settings.cardBlurRadiusDp.dp
    } else null
    val cardOpacity = settings.cardOpacity?.div(100f)
        ?: if (cardBlurRadius == null) 1f else 0.46f + wallpaperOpacity * 0.32f

    CompositionLocalProvider(
        LocalIsDarkTheme provides isDark,
        LocalBackGestures provides BackGestures(settings.predictiveBack, settings.swipeBack),
        LocalWallpaper provides remember(wallpaper) { wallpaper?.asImageBitmap() },
        LocalWallpaperOpacity provides wallpaperOpacity,
        LocalCardStyle provides CardStyle(opacity = cardOpacity, blurRadius = cardBlurRadius),
    ) {
        MiuixTheme(colors = accentColors(themeSeed, isDark)) {
            Box(Modifier.fillMaxSize()) {
                CardWallpaper(content = content)
            }
        }
    }
}

@Composable
private fun accentColors(seed: Int?, isDark: Boolean): Colors {
    val base = if (isDark) DarkColors else LightColors
    if (seed == null) return base

    val controller = remember(seed, isDark) {
        ThemeController(
            colorSchemeMode = if (isDark) ColorSchemeMode.MonetDark else ColorSchemeMode.MonetLight,
            keyColor = Color(seed),
        )
    }
    val accent = controller.currentColors()
    return remember(base, accent) {
        base.copy(
            primary = accent.primary,
            onPrimary = accent.onPrimary,
            primaryVariant = accent.primaryVariant,
            onPrimaryVariant = accent.onPrimaryVariant,
            primaryContainer = accent.primaryContainer,
            onPrimaryContainer = accent.onPrimaryContainer,
            disabledPrimary = accent.disabledPrimary,
            disabledOnPrimary = accent.disabledOnPrimary,
            disabledPrimaryButton = accent.disabledPrimaryButton,
            disabledOnPrimaryButton = accent.disabledOnPrimaryButton,
            disabledPrimarySlider = accent.disabledPrimarySlider,
        )
    }
}

private fun wallpaperSeedColor(bitmap: Bitmap): Int? {
    val scale = 112f / maxOf(bitmap.width, bitmap.height)
    val width = (bitmap.width * scale).roundToInt().coerceIn(1, bitmap.width)
    val height = (bitmap.height * scale).roundToInt().coerceIn(1, bitmap.height)
    val sample = bitmap.scale(width, height, filter = true)
    val pixels = IntArray(width * height)
    try {
        sample.getPixels(pixels, 0, width, 0, 0, width, height)
    } finally {
        if (sample !== bitmap) sample.recycle()
    }
    val opaque = pixels.filter { it ushr 24 >= 0x80 }.toIntArray()
    if (opaque.isEmpty()) return null
    val colors = QuantizerCelebi.quantize(opaque, 64)
    return Score.score(colors, 1, null, true).firstOrNull()
        ?: colors.maxByOrNull { it.value }?.key
}
