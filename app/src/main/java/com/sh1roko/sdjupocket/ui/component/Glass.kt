package com.sh1roko.sdjupocket.ui.component

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import com.sh1roko.sdjupocket.ui.theme.LocalIsDarkTheme
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 是否支持真正的背景模糊（Android 12 / API 31+ 的 RenderEffect）。
 *
 * 说明：Compose 的 Modifier.blur 只能模糊自己绘制的内容，拿不到窗口背后的像素，
 * 所以这里用「半透明 + 高光描边」模拟液态玻璃；API>=31 时降低不透明度让内容更透出来，
 * API<31 时提高不透明度作为降级（仍保留圆角 + 阴影的悬浮观感）。
 */
val supportsRealBlur: Boolean
    get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

/**
 * 液态玻璃背景：半透明渐变 + 顶部高光描边 + 阴影。
 * [enabled] 为 false 时退化为不透明的普通卡片背景。
 */
fun Modifier.glassSurface(
    shape: Shape,
    enabled: Boolean,
    darkTheme: Boolean,
): Modifier {
    val base = if (darkTheme) Color(0xFF1B1B1F) else Color(0xFFFFFFFF)
    val fill: Color = when {
        !enabled -> if (darkTheme) Color(0xF21B1B1F) else Color(0xF2FFFFFF)
        supportsRealBlur -> base.copy(alpha = if (darkTheme) 0.58f else 0.62f)
        else -> base.copy(alpha = if (darkTheme) 0.86f else 0.88f)
    }
    val borderBrush = Brush.verticalGradient(
        listOf(
            Color.White.copy(alpha = if (darkTheme) 0.28f else 0.75f),
            Color.White.copy(alpha = 0.02f),
        )
    )
    return this
        .shadow(elevation = if (enabled) 14.dp else 2.dp, shape = shape, clip = false)
        .clip(shape)
        .background(fill)
        .then(
            if (enabled) {
                Modifier.border(width = 1.dp, brush = borderBrush, shape = shape)
            } else {
                Modifier
            }
        )
}

/**
 * 模糊顶栏：替身给 MainScreen 用（原 SmallTopAppBar 是纯色底，无法透出内容）。
 *
 * 接线示例（由 lead 在 MainScreen 执行）：
 *   topBar = { GlassTopBar(title = stringResource(R.string.app_name), blurred = settings.blurTopBar) }
 */
@Composable
fun GlassTopBar(
    title: String,
    blurred: Boolean,
    modifier: Modifier = Modifier,
) {
    val dark = LocalIsDarkTheme.current
    Box(
        modifier = modifier
            .fillMaxWidth()
            .glassSurface(shape = androidx.compose.ui.graphics.RectangleShape, enabled = blurred, darkTheme = dark)
            .statusBarsPadding()
            .height(56.dp)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            text = title,
            style = MiuixTheme.textStyles.title3,
            color = MiuixTheme.colorScheme.onBackground,
        )
    }
}
