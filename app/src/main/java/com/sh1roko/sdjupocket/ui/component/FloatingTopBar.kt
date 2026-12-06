package com.sh1roko.sdjupocket.ui.component

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.roundToInt

/**
 * 悬浮顶栏：和悬浮底栏共用同一层玻璃表面（[floatingBarSurface]）的胶囊。
 *
 * [backdrop] 是「壁纸 + 页面内容」的采样层；[isBlurEnabled] 为 false 时退化为实色胶囊。
 * 栏身自己吃掉点击，不会穿透到滚到栏下的内容。
 */
@Composable
fun FloatingTopBar(
    backdrop: Backdrop?,
    isBlurEnabled: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val style = rememberFloatingBarStyle(isBlurEnabled)
    Box(
        modifier = modifier
            .floatingBarSurface(style, backdrop, isBlurEnabled)
            .height(FloatingBarHeight)
            .pointerInput(Unit) {
                detectTapGestures { /* Consume click */ }
            }
            .padding(4.dp),
        contentAlignment = Alignment.Center,
        content = content,
    )
}

/**
 * 悬浮顶栏的一页内容：标题居中、操作按钮靠右，标题字号字重与 Miuix 的 SmallTopAppBar 相同。
 * 标题两侧留出等宽的空间，所以标题始终居中，也不会撞到操作按钮。
 */
@Composable
fun FloatingTopBarContent(
    title: String,
    modifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Layout(
        modifier = modifier,
        content = {
            Box(
                modifier = Modifier.layoutId("title").padding(horizontal = 16.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = title,
                    color = MiuixTheme.colorScheme.onSurface,
                    maxLines = 1,
                    fontSize = MiuixTheme.textStyles.title3.fontSize,
                    fontWeight = FontWeight.Medium,
                    overflow = TextOverflow.Ellipsis,
                    softWrap = false,
                )
            }
            Row(
                modifier = Modifier.layoutId("actions").padding(end = 12.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
                content = actions,
            )
        },
    ) { measurables, constraints ->
        val actionsPlaceable = measurables
            .first { it.layoutId == "actions" }
            .measure(constraints.copy(minWidth = 0, minHeight = 0))
        val sideWidth = (constraints.maxWidth - 32.dp.roundToPx()) / 2f
        val titleMaxWidth = (sideWidth - actionsPlaceable.width).roundToInt().coerceAtLeast(0)
        val titlePlaceable = measurables
            .first { it.layoutId == "title" }
            .measure(constraints.copy(minWidth = 0, maxWidth = titleMaxWidth, minHeight = 0))

        layout(constraints.maxWidth, constraints.maxHeight) {
            val centerY = constraints.maxHeight / 2
            titlePlaceable.placeRelative(
                x = (constraints.maxWidth - titlePlaceable.width) / 2,
                y = centerY - titlePlaceable.height / 2,
            )
            actionsPlaceable.placeRelative(
                x = constraints.maxWidth - actionsPlaceable.width,
                y = centerY - actionsPlaceable.height / 2,
            )
        }
    }
}
