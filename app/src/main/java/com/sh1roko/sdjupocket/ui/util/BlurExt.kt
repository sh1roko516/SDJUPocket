package com.sh1roko.sdjupocket.ui.util

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.sh1roko.sdjupocket.data.local.SettingsStore
import com.sh1roko.sdjupocket.ui.theme.LocalIsDarkTheme
import com.sh1roko.sdjupocket.ui.theme.WallpaperBackground
import com.sh1roko.sdjupocket.ui.theme.drawWallpaperBackground
import com.sh1roko.sdjupocket.ui.theme.pageBackgroundColor
import com.sh1roko.sdjupocket.ui.theme.rememberWallpaperBackground
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.drawBackdrop
import top.yukonga.miuix.kmp.blur.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.blur.runtimeShaderEffect
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 栏贴着屏幕边缘的那一侧：顶栏是上沿，底栏是下沿。另一侧是分界线，那里完全清晰。 */
enum class BarEdge { Top, Bottom }

/** 页面边缘是否允许内容在栏下滚过。滚动内容要在末尾留出栏的高度。 */
data class InkBars(val top: Boolean = false, val bottom: Boolean = false)

val LocalInkBars = staticCompositionLocalOf { InkBars() }

/** 设备支持运行时着色器（Android 13+）才有墨水效果，否则栏保持原样。 */
val supportsInkBars: Boolean
    get() = isRuntimeShaderSupported()

/**
 * 栏效果的采样层，由 [rememberBarBackdrops] 创建、[InkContentHost] 录制。
 *
 * 墨水栏要两份：[inkWallpaper] 是「清水」（壁纸，加上页面自带的背景），[inkContent] 是「墨水」（页面内容）；
 * 悬浮液态玻璃要把清水一起折射，用两者合一的 [glass]。
 */
class BarBackdrops(
    val inkWallpaper: LayerBackdrop?,
    val inkContent: LayerBackdrop?,
    val glass: LayerBackdrop?,
) {
    /** 墨水栏是否可用。 */
    val ink: Boolean
        get() = inkWallpaper != null && inkContent != null
}

/**
 * 页面内容的宿主：把内容录进 [backdrops] 需要的采样层。
 *
 * 边缘渐隐作用于内容层。玻璃采样包含渐隐，固定模糊栏仍取原始内容。
 */
@Composable
fun InkContentHost(
    backdrops: BarBackdrops?,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier = Modifier.fillMaxSize()
            .then(if (backdrops?.glass != null) Modifier.layerBackdrop(backdrops.glass) else Modifier),
    ) {
        // 只录不画的采样层：这个 Box 不往屏幕上多画东西。
        if (backdrops?.inkWallpaper != null) {
            Box(Modifier.matchParentSize().layerBackdrop(backdrops.inkWallpaper))
        }
        Box(
            modifier = modifier.fillMaxSize()
                .then(if (backdrops?.inkContent != null) Modifier.layerBackdrop(backdrops.inkContent) else Modifier),
            contentAlignment = Alignment.TopCenter,
            content = content,
        )
    }
}

/**
 * 按需创建栏效果的采样层。[ink] 是墨水栏（顶栏或底栏），[glass] 是悬浮液态玻璃栏。
 *
 * [water] 画在壁纸之后、属于「清水」：页面自带不透明背景时（如关于页的渐变）传进来，
 * 否则墨水化开处露出来的是壁纸而不是页面底色。
 */
@Composable
fun rememberBarBackdrops(
    ink: Boolean,
    glass: Boolean,
    water: (DrawScope.() -> Unit)? = null,
): BarBackdrops? {
    if (!ink && !glass) return null
    val wallpaper = rememberWallpaperBackground()
    val clearWater: DrawScope.() -> Unit = {
        drawBarWallpaper(wallpaper, water)
    }
    val inkWallpaper = if (ink) rememberLayerBackdrop(onDraw = clearWater) else null
    val inkContent = if (ink) rememberLayerBackdrop() else null
    val glassLayer = if (glass) {
        rememberLayerBackdrop(
            onDraw = {
                clearWater()
                drawContent()
            },
        )
    } else {
        null
    }
    return BarBackdrops(inkWallpaper, inkContent, glassLayer)
}

internal fun DrawScope.drawBarWallpaper(
    wallpaper: WallpaperBackground,
    water: (DrawScope.() -> Unit)?,
) {
    with(wallpaper) { drawWallpaperBackground(bitmap, opacity, backgroundColor) }
    water?.invoke(this)
}

/** 磨砂带（模糊壁纸）最强处的高斯 sigma，在贴着屏幕边缘的那一侧。 */
private val InkMaxSigma = 9.dp

/** 页面内容先散开，再随靠近屏幕边缘逐渐减淡，保留颜色和大体轮廓。 */
private val InkBlurSpan = 48.dp

/** Soft tint at the outer edge of a docked blur bar. */
@Composable
internal fun Modifier.barEdgeFade(edge: BarEdge, range: Float = 1f, strength: Float = 1f): Modifier {
    val color = MiuixTheme.colorScheme.background
    val dark = LocalIsDarkTheme.current
    val opacity = ((if (dark) 0.64f else 0.55f) * strength).coerceIn(0f, 0.86f)
    if (opacity == 0f) return this
    return drawWithCache {
        val length = (InkBlurSpan.toPx() * range).coerceAtMost(size.height)
        val outside = if (edge == BarEdge.Top) 0f else size.height
        val inside = if (edge == BarEdge.Top) length else size.height - length
        val stops = listOf(
            color.copy(alpha = opacity),
            color.copy(alpha = opacity * 0.76f),
            color.copy(alpha = opacity * 0.26f),
            color.copy(alpha = 0f),
        )
        val brush = if (edge == BarEdge.Top) {
            Brush.verticalGradient(stops, startY = outside, endY = inside)
        } else {
            Brush.verticalGradient(stops.asReversed(), startY = inside, endY = outside)
        }
        onDrawBehind { if (length > 0f) drawRect(brush) }
    }
}

// Shared, stationary per-pixel noise for the ink gradient and frosted card surfaces.
internal const val PIXEL_NOISE = "fract(sin(dot(coord, float2(12.9898, 78.233))) * 43758.5453)"

/**
 * 栏的模糊着色器，横向、纵向各跑一遍。
 *
 * v 是从分界线到屏幕边缘的归一化距离。磨砂带在整个栏高内加深模糊；页面内容先散开，再渐淡但保留一部分颜色。
 *
 * 取样范围是墨水层加上它外侧的一圈真实内容（[u_minSample]、[u_maxSample]）。超出范围的地方（贴着屏幕边缘的一侧、屏幕左右两沿）
 * 没有内容可取，按镜像延展：直接夹紧到边界的话，模糊核的离散取样会逐级撞线跳变，出来是一道道横纹；
 * 不处理则取到透明像素，磨砂带在屏幕上下沿变成半透明，底下没模糊的原样内容会透出来。
 * 全分辨率、逐像素连续变化，没有分档的接缝；输出前加 ±0.5/255 的抖动，暗部渐变不会出色带。
 */
private const val INK_BLUR_SHADER = """
uniform shader content;
uniform float2 u_barSize;
uniform float2 u_layerOffset;
uniform float2 u_minSample;
uniform float2 u_maxSample;
uniform float2 u_axis;
uniform float u_edgeSign;
uniform float u_maxSigma;
uniform float u_blurEnd;
uniform float u_fadeStrength;
uniform float u_finish;

float2 mirror(float2 s) {
    float2 len = max(u_maxSample - u_minSample, float2(1.0));
    float2 t = mod(abs(s - u_minSample), 2.0 * len);
    return u_minSample + min(t, 2.0 * len - t);
}

half4 main(float2 coord) {
    float depth = coord.y + u_layerOffset.y;
    float v = u_edgeSign < 0.0 ? 1.0 - depth / u_barSize.y : depth / u_barSize.y;
    v = clamp(v, 0.0, 1.0);
    float b = clamp(v / u_blurEnd, 0.0, 1.0);
    float sigma = u_maxSigma * b * b * (3.0 - 2.0 * b);
    float4 c = float4(content.eval(coord));
    if (sigma >= 0.5) {
        float reach = 2.6 * sigma;
        // Use midpoint samples on both sides. A separate centre sample would
        // over-weight the unblurred image and leave a sharp ghost behind.
        c = float4(0.0);
        float total = 0.0;
        for (int i = 0; i < 32; i++) {
            float d = (float(i) + 0.5) * reach / 32.0;
            float w = exp(-d * d / (2.0 * sigma * sigma));
            float2 ahead = mirror(coord + u_axis * d);
            float2 behind = mirror(coord - u_axis * d);
            c += float(w) * (float4(content.eval(ahead)) + float4(content.eval(behind)));
            total += 2.0 * w;
        }
        c /= total;
    }
    if (u_finish > 0.5 && u_fadeStrength > 0.0) {
        float f = smoothstep(0.0, u_blurEnd, v);
        float alpha = 1.0 - u_fadeStrength * f;
        float dither = $PIXEL_NOISE - 0.5;
        c = float4((c.rgb + dither * c.a / 255.0) * alpha, c.a * alpha);
    }
    return half4(c);
}
"""

/**
 * 把 [content]（顶栏/底栏）放在墨水层上；[edge] 是贴着屏幕边缘的一侧。
 *
 * 下面两层：不透明的模糊壁纸（整条磨砂带），和进栏后才散开、变淡的墨水（滚到栏边的页面内容）。
 * [ink] 为 null（没开模糊，或设备不支持）时只铺页面底色，栏是不透明的、保持原样。
 * 贴近系统栏的一侧叠加柔和的渐隐，让栏下正文平滑融入壁纸。
 */
@Composable
fun BlurredBar(
    ink: BarBackdrops?,
    edge: BarEdge,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val wallpaper = ink?.inkWallpaper
    val inkContent = ink?.inkContent
    val blurred = wallpaper != null && inkContent != null
    val settings by SettingsStore.get(LocalContext.current).settings.collectAsState()
    val range = (if (edge == BarEdge.Top) settings.topBarBlurRange else settings.bottomBarBlurRange) / 100f
    val strength = (if (edge == BarEdge.Top) settings.topBarBlurStrength else settings.bottomBarBlurStrength) / 100f
    Box(modifier) {
        if (blurred && strength > 0f) {
            Box(Modifier.matchParentSize().barBlur(wallpaper, edge, isContent = false, range = range, strength = strength))
            Box(Modifier.matchParentSize().barBlur(inkContent, edge, isContent = true, range = range, strength = strength))
            Box(Modifier.matchParentSize().barEdgeFade(edge, range, strength * 0.32f))
        } else if (!blurred) {
            Box(Modifier.matchParentSize().background(pageBackgroundColor()))
        }
        content()
    }
}

private fun Modifier.barBlur(
    backdrop: LayerBackdrop,
    edge: BarEdge,
    isContent: Boolean,
    range: Float,
    strength: Float,
): Modifier = drawBackdrop(
    backdrop = backdrop,
    shape = { RectangleShape },
    effects = {
        val sigma = InkMaxSigma.toPx() * strength
        // 外侧多录一圈真实内容，模糊核在那边取到的是栏外真正的页面。
        padding = kotlin.math.ceil(2.6f * sigma + 1f)
        val height = size.height.coerceAtLeast(1f)
        val blurEnd = (InkBlurSpan.toPx() * range / height).coerceAtMost(1f)
        val fadeStrength = if (isContent) (0.58f * strength).coerceAtMost(0.82f) else 0f
        val minY = if (edge == BarEdge.Bottom) 0.5f else padding + 0.5f
        val maxY = padding + size.height + (if (edge == BarEdge.Top) padding else 0f) - 0.5f
        for (pass in 0..1) {
            runtimeShaderEffect(
                key = if (pass == 0) "SdjuInkBlurH" else "SdjuInkBlurV",
                shaderString = INK_BLUR_SHADER,
                uniformShaderName = "content",
            ) {
                setFloatUniform("u_barSize", size.width, size.height)
                setFloatUniform("u_layerOffset", -padding, -padding)
                setFloatUniform("u_minSample", padding + 0.5f, minY)
                setFloatUniform("u_maxSample", padding + size.width - 0.5f, maxY)
                setFloatUniform("u_axis", if (pass == 0) 1f else 0f, if (pass == 0) 0f else 1f)
                setFloatUniform("u_edgeSign", if (edge == BarEdge.Bottom) 1f else -1f)
                setFloatUniform("u_maxSigma", sigma)
                setFloatUniform("u_blurEnd", blurEnd)
                setFloatUniform("u_fadeStrength", fadeStrength)
                setFloatUniform("u_finish", if (pass == 0) 0f else 1f)
            }
        }
    },
)
