package com.sh1roko.sdjupocket.ui.theme

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.IntSize
import com.sh1roko.sdjupocket.ui.component.BackGestures
import com.sh1roko.sdjupocket.ui.component.CardStyle
import com.sh1roko.sdjupocket.ui.component.CardWallpaper
import com.sh1roko.sdjupocket.ui.component.LocalBackGestures
import com.sh1roko.sdjupocket.ui.component.LocalCardStyle
import kotlin.math.roundToInt
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.Colors
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController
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

/** 页面底色 + 居中裁切铺满的壁纸。屏幕上的根背景和画进采样层的副本共用这一份绘制，保证两处像素一致。 */
fun DrawScope.drawWallpaperBackground(bitmap: ImageBitmap?, opacity: Float, backgroundColor: Color) {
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
data class WallpaperBackground(
    val bitmap: ImageBitmap?,
    val opacity: Float,
    val backgroundColor: Color,
)

@Composable
fun rememberWallpaperBackground(): WallpaperBackground {
    val bitmap = LocalWallpaper.current
    val opacity = LocalWallpaperOpacity.current
    val backgroundColor = MiuixTheme.colorScheme.background
    return remember(bitmap, opacity, backgroundColor) { WallpaperBackground(bitmap, opacity, backgroundColor) }
}

/** 宿主已解析的栏样式。强度和范围均以百分比表示。 */
data class BarStyle(
    val blurTopBar: Boolean = false,
    val blurBottomBar: Boolean = false,
    val floatingTopBar: Boolean = false,
    val floatingBottomBar: Boolean = false,
    val topBarBlurStrength: Int = 100,
    val bottomBarBlurStrength: Int = 100,
    val topBarBlurRange: Int = 100,
    val bottomBarBlurRange: Int = 100,
) {
    internal fun dockedTopBlur(supported: Boolean) =
        supported && blurTopBar && !floatingTopBar && topBarBlurStrength > 0

    internal fun dockedBottomBlur(supported: Boolean, hasInset: Boolean) =
        supported && hasInset && blurBottomBar && !floatingBottomBar && bottomBarBlurStrength > 0
}

internal val LocalBarStyle = compositionLocalOf { BarStyle() }

/** 只接收展示参数，预览和独立页面无需访问宿主存储。 */
@Composable
fun PocketTheme(
    isDark: Boolean,
    seed: Int? = null,
    wallpaper: ImageBitmap? = null,
    wallpaperOpacity: Float = 0f,
    cards: CardStyle = CardStyle(),
    bars: BarStyle = BarStyle(),
    gestures: BackGestures = BackGestures(),
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(
        LocalIsDarkTheme provides isDark,
        LocalBackGestures provides gestures,
        LocalWallpaper provides wallpaper,
        LocalWallpaperOpacity provides wallpaperOpacity,
        LocalCardStyle provides cards,
        LocalBarStyle provides bars,
    ) {
        MiuixTheme(colors = accentColors(seed, isDark)) {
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
