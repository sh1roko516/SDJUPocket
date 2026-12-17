// Adapted from compose-miuix-ui example (IosLiquidGlassNavigationBar) — Apache 2.0.

package com.sh1roko.sdjupocket.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.unit.dp
import com.sh1roko.sdjupocket.ui.component.liquid.lens
import com.sh1roko.sdjupocket.ui.component.liquid.vibrancy
import com.sh1roko.sdjupocket.ui.theme.LocalIsDarkTheme
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.blur
import top.yukonga.miuix.kmp.blur.drawBackdrop
import top.yukonga.miuix.kmp.blur.highlight.BloomStroke
import top.yukonga.miuix.kmp.blur.highlight.Highlight
import top.yukonga.miuix.kmp.blur.highlight.LightPosition
import top.yukonga.miuix.kmp.blur.highlight.LightSource
import top.yukonga.miuix.kmp.blur.sensor.rememberDeviceTilt
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** 栏身边缘的高光；悬浮底栏的选中指示块也用它（见 [rememberGravityRotatedHighlight]）。 */
internal val iosIndicatorSpecular: Highlight = Highlight(
    width = 1.dp,
    alpha = 1f,
    style = BloomStroke(
        color = Color.White.copy(alpha = 0.12f),
        innerBlurRadius = 2.0.dp,
        primaryLight = LightSource(
            position = LightPosition(0.5f, -0.3f, -0.05f),
            color = Color.White,
            intensity = 1f,
        ),
        secondaryLight = LightSource(
            position = LightPosition(0.5f, 0.8f, -0.5f),
            color = Color.White,
            intensity = 0.4f,
        ),
        dualPeak = true,
    ),
)

// Mirrors miuix-blur HighlightStyle's LIGHT_REF — keep in sync.
private const val LIGHT_REF_X = 0.5f
private const val LIGHT_REF_Y = 0.7f
private const val GRAVITY_DIR_THRESHOLD_SQ = 0.01f // |g_xy| > 0.1, ≈ 6° tilt
private const val GRAVITY_ANGLE_STEP_RAD = (3.0 * PI / 180.0).toFloat()

// The two bars and the selected pill share one lifecycle-bound tilt listener.
internal val LocalBarGravity = compositionLocalOf<State<Float>?> { null }

/** Tracks gravity for a `dualPeak` highlight's primary light, with an extra UV-clockwise offset on top. */
@Composable
internal fun rememberQuantizedGravityAngle(): State<Float> {
    val tiltState = rememberDeviceTilt()
    return remember(tiltState) {
        derivedStateOf {
            val tilt = tiltState.value
            val magnitudeSquared = tilt.gravityX * tilt.gravityX + tilt.gravityY * tilt.gravityY
            if (magnitudeSquared > GRAVITY_DIR_THRESHOLD_SQ) {
                (atan2(tilt.gravityY, tilt.gravityX) / GRAVITY_ANGLE_STEP_RAD).roundToInt() * GRAVITY_ANGLE_STEP_RAD
            } else {
                (-PI / 2).toFloat()
            }
        }
    }
}

@Composable
internal fun rememberGravityRotatedHighlight(
    base: Highlight,
    extraDegrees: Float = 0f,
): State<Highlight> {
    val baseStyle = base.style as BloomStroke
    val angle = LocalBarGravity.current ?: return rememberUpdatedState(base)
    return remember(angle, base, extraDegrees) {
        derivedStateOf {
            val basePrimary = baseStyle.primaryLight
            val rad = angle.value + (extraDegrees * PI / 180.0).toFloat()
            base.copy(
                style = baseStyle.copy(
                    primaryLight = basePrimary.copy(
                        position = LightPosition(
                            x = LIGHT_REF_X + cos(rad),
                            y = LIGHT_REF_Y + sin(rad),
                            z = basePrimary.position.z,
                        ),
                    ),
                ),
            )
        }
    }
}

/** 悬浮顶栏与悬浮底栏共用的胶囊形状和高度。 */
internal val FloatingBarShape: Shape = CircleShape
internal val FloatingBarHeight = 64.dp

/**
 * 悬浮栏的外观：底色、投影和边缘高光。顶栏和底栏各 remember 一份，取值完全相同，
 * 所以两处是同一种玻璃。
 */
@Stable
internal class FloatingBarStyle(
    val containerColor: Color,
    val shadow: Shadow,
    val baseHighlight: State<Highlight>,
)

@Composable
internal fun rememberFloatingBarStyle(isBlurEnabled: Boolean): FloatingBarStyle {
    val isInDark = LocalIsDarkTheme.current
    // 玻璃底色：KernelSU 同款低不透明度，让背后内容透出来（文字仍用 onSurface 保证对比）
    val glassBase = if (isInDark) Color(0xFF1C1C1E) else Color(0xFFF7F7FA)
    val containerColor = if (isBlurEnabled) {
        glassBase.copy(alpha = if (isInDark) 0.37f else 0.42f)
    } else {
        glassBase
    }
    val shadow = Shadow(
        radius = 10.dp,
        color = Color.Black,
        alpha = if (isInDark) 0.2f else 0.1f,
    )
    val baseHighlight = rememberGravityRotatedHighlight(iosIndicatorSpecular, extraDegrees = -45f)
    return remember(containerColor, shadow, baseHighlight) {
        FloatingBarStyle(containerColor, shadow, baseHighlight)
    }
}

/**
 * 悬浮栏表面：液态玻璃开启时是「折射 + 模糊 + 高光」，关闭时是实色胶囊；两种都把内容裁成胶囊形。
 *
 * 顶栏和底栏都走这一份，[backdrop] 是「壁纸 + 页面内容」的采样层。
 * [layerBlock] 原样交给 drawBackdrop，供栏自身做变换（悬浮底栏按压时的缩放）。
 */
internal fun Modifier.floatingBarSurface(
    style: FloatingBarStyle,
    backdrop: Backdrop?,
    isBlurEnabled: Boolean,
    layerBlock: (GraphicsLayerScope.() -> Unit)? = null,
): Modifier = dropShadow(FloatingBarShape, style.shadow).then(
    if (isBlurEnabled && backdrop != null) {
        Modifier.drawBackdrop(
            backdrop = backdrop,
            shape = { FloatingBarShape },
            effects = {
                padding = maxOf(padding, 40.dp.toPx())
                vibrancy()
                blur(2.dp.toPx(), 2.dp.toPx())
                lens(
                    refractionHeight = 16.dp.toPx(),
                    refractionAmount = 12.dp.toPx(),
                )
            },
            highlight = { style.baseHighlight.value.copy(alpha = 0.75f) },
            layerBlock = layerBlock,
            onDrawSurface = { drawRect(style.containerColor) },
        )
    } else {
        Modifier
            .clip(FloatingBarShape)
            .background(style.containerColor)
    },
)
