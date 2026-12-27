package com.sh1roko.sdjupocket.ui.component

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.ChecksSdkIntAtLeast
import androidx.annotation.RequiresApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.sh1roko.sdjupocket.ui.component.liquid.lens
import com.sh1roko.sdjupocket.ui.component.liquid.vibrancy
import com.sh1roko.sdjupocket.ui.theme.WallpaperSurface
import com.sh1roko.sdjupocket.ui.util.PIXEL_NOISE
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.blur
import top.yukonga.miuix.kmp.blur.drawBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.squircle.squircleClip
import top.yukonga.miuix.kmp.theme.MiuixTheme

@get:ChecksSdkIntAtLeast(api = Build.VERSION_CODES.TIRAMISU)
val supportsCardBlur: Boolean
    get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

enum class CardFinish { None, Translucent, Gaussian, Frosted, Liquid }

data class CardStyle(
    val effect: CardFinish = CardFinish.None,
    val opacity: Float = 1f,
    val blurRadius: Dp? = null,
    val strength: Float = 0f,
)

val LocalCardStyle = compositionLocalOf { CardStyle() }
private val LocalCardBackdrop = compositionLocalOf<LayerBackdrop?> { null }
private val LocalInsideCard = compositionLocalOf { false }

/** Capture only the wallpaper. Cards and navigation chrome can then each sample their own layers. */
@Composable
internal fun BoxScope.CardWallpaper(
    visible: Boolean = true,
    reuseParentBackdrop: Boolean = false,
    content: @Composable () -> Unit,
) {
    val style = LocalCardStyle.current
    val parentBackdrop = LocalCardBackdrop.current
    val wallpaperBackdrop = if (visible && style.blurRadius != null &&
        !(reuseParentBackdrop && parentBackdrop != null)
    ) rememberLayerBackdrop() else null
    if (visible) {
        val modifier = Modifier.matchParentSize()
        WallpaperSurface(if (wallpaperBackdrop == null) modifier else modifier.layerBackdrop(wallpaperBackdrop))
    }
    CompositionLocalProvider(
        LocalCardBackdrop provides (wallpaperBackdrop ?: parentBackdrop),
        content = content,
    )
}

/** Pages with a custom background (About) must sample that background instead of the global image. */
@Composable
internal fun BoxScope.CardBackground(
    draw: DrawScope.() -> Unit,
    content: @Composable () -> Unit,
) {
    val backdrop = if (LocalCardStyle.current.blurRadius != null) rememberLayerBackdrop(onDraw = draw) else null
    if (backdrop != null) Spacer(Modifier.matchParentSize().layerBackdrop(backdrop))
    CompositionLocalProvider(LocalCardBackdrop provides backdrop, content = content)
}

@Composable
fun AppCard(
    modifier: Modifier = Modifier,
    insideMargin: PaddingValues = CardDefaults.InsideMargin,
    content: @Composable ColumnScope.() -> Unit,
) {
    val defaultColors = CardDefaults.defaultColors()
    val style = LocalCardStyle.current
    val fill = defaultColors.color.copy(alpha = style.opacity)
    val backdrop = LocalCardBackdrop.current
    val sample = style.blurRadius != null && backdrop != null
    Card(
        modifier = if (sample) {
            val radius = CardDefaults.CornerRadius
            val shape = if (style.effect == CardFinish.Liquid) RoundedCornerShape(radius) else RectangleShape
            modifier.squircleClip(cornerRadius = radius).cardBackdrop(requireNotNull(backdrop), shape, style, fill)
        } else modifier,
        insideMargin = insideMargin,
        colors = CardDefaults.defaultColors(
            color = if (sample) Color.Transparent else fill,
            contentColor = defaultColors.contentColor,
        ),
    ) {
        CompositionLocalProvider(LocalInsideCard provides true) { content() }
    }
}

/** A control inside a card needs only a track tint. Sampling the wallpaper again would erase the card. */
@Composable
fun Modifier.cardControlSurface(): Modifier {
    val style = LocalCardStyle.current
    val colors = MiuixTheme.colorScheme
    val shape = RoundedCornerShape(12.dp)
    if (style.effect == CardFinish.None) return background(colors.surface, shape)
    if (LocalInsideCard.current) return background(colors.onSurface.copy(alpha = 0.06f), shape)
    val fill = colors.surfaceContainer.copy(alpha = style.opacity)
    val backdrop = LocalCardBackdrop.current
    return if (style.blurRadius == null || backdrop == null) background(fill, shape)
    else cardBackdrop(backdrop, shape, style, fill)
}

// Apply grain at display resolution after blur. A single immutable shader is shared by
// every card, with no per-frame random texture allocation or changes while scrolling.
@RequiresApi(33)
private object FrostedGlass {
    val grain = ShaderBrush(RuntimeShader("""
        half4 main(float2 coord) {
            float grain = $PIXEL_NOISE;
            return half4(grain, grain, grain, 1.0);
        }
    """))
}

fun DrawScope.frostedFinish(strength: Float) {
    if (Build.VERSION.SDK_INT >= 33 && strength > 0f) {
        drawRect(FrostedGlass.grain, alpha = 0.13f * strength)
    }
}

fun Modifier.cardBackdrop(
    backdrop: LayerBackdrop,
    shape: Shape,
    style: CardStyle,
    fill: Color,
    preBlurred: Boolean = false,
): Modifier = if (!preBlurred && style.blurRadius == null) background(fill, shape) else drawBackdrop(
    backdrop = backdrop,
    shape = { shape },
    effects = {
        val liquid = style.effect == CardFinish.Liquid
        if (liquid || style.effect == CardFinish.Frosted) vibrancy()
        if (!preBlurred) {
            val radius = requireNotNull(style.blurRadius).toPx()
            blur(radius, radius)
        }
        if (liquid) {
            val edge = minOf(16.dp.toPx(), size.minDimension * 0.32f)
            lens(refractionHeight = edge, refractionAmount = edge * style.strength)
        }
    },
    highlight = if (style.effect == CardFinish.Liquid) {
        { iosIndicatorSpecular.copy(alpha = 0.75f) }
    } else null,
    onDrawSurface = {
        drawRect(fill)
        if (style.effect == CardFinish.Frosted) frostedFinish(style.strength)
    },
)
