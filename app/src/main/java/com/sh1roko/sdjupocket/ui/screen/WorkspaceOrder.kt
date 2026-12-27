package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.sh1roko.sdjupocket.ui.component.AppCard
import com.sh1roko.sdjupocket.ui.component.SettingActionRow
import com.sh1roko.sdjupocket.ui.component.pageInteraction
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** Keep the measured order fixed until drop. Row heights vary with the font and missing IDs. */
@Composable
internal fun <T> WorkspaceOrder(
    items: List<T>,
    scroll: ScrollState,
    padding: PaddingValues,
    id: (T) -> String,
    label: (T) -> String,
    reorder: (List<T>) -> Unit,
    content: @Composable RowScope.(T) -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    val heights = remember { mutableStateMapOf<String, Int>() }
    var from by remember(items) { mutableIntStateOf(-1) }
    var menu by remember(items) { mutableIntStateOf(-1) }
    var top by remember { mutableFloatStateOf(0f) }
    var center by remember { mutableFloatStateOf(0f) }
    var pressScroll by remember { mutableIntStateOf(0) }
    var distance by remember { mutableFloatStateOf(0f) }
    val shift = { distance + scroll.value - pressScroll }
    val density = LocalDensity.current
    val edge = with(density) { 44.dp.toPx() }
    val start = with(density) { padding.calculateTopPadding().toPx() } + edge
    val bottom = with(density) { padding.calculateBottomPadding().toPx() } + edge
    val move by rememberUpdatedState<(Int, Int) -> Unit> { index, to ->
        if (index != to && index in items.indices && to in items.indices) {
            reorder(items.toMutableList().apply { add(to, removeAt(index)) })
        }
    }
    val target by remember(items) {
        derivedStateOf {
            if (from < 0) -1 else {
                var boundary = 0
                val y = center + shift()
                items.indexOfFirst {
                    boundary += heights[id(it)] ?: 0
                    y < boundary
                }.takeIf { it >= 0 } ?: items.lastIndex
            }
        }
    }
    LaunchedEffect(from, start, bottom) {
        if (from < 0) return@LaunchedEffect
        while (true) {
            withFrameNanos { }
            val y = top + center + shift()
            val end = scroll.viewportSize - bottom
            val delta = when {
                y < start -> y - start
                y > end -> y - end
                else -> 0f
            }
            if (delta != 0f) scroll.scrollBy(delta.coerceIn(-edge, edge) * 0.12f)
        }
    }
    if (menu in items.indices) {
        WorkspaceDialog("移动“${label(items[menu])}”", { menu = -1 }) {
            if (menu > 0) SettingActionRow("上移", { move(menu, menu - 1); menu = -1 })
            if (menu < items.lastIndex) SettingActionRow("下移", { move(menu, menu + 1); menu = -1 })
        }
    }
    Column(Modifier.onGloballyPositioned { top = it.positionInRoot().y }.padding(horizontal = 16.dp)) {
        items.forEachIndexed { index, item ->
            val identifier = id(item)
            key(identifier) {
                val moving = index == from
                val step = items.getOrNull(from)?.let { heights[id(it)] }?.toFloat() ?: 0f
                val offset by animateFloatAsState(
                    when {
                        index > from && index <= target -> -step
                        index >= target && index < from -> step
                        else -> 0f
                    }, tween(if (from < 0) 0 else 145), label = "workspace order",
                )
                AppCard(
                    Modifier.fillMaxWidth().onSizeChanged { heights[identifier] = it.height }
                        .zIndex(if (moving) 1f else 0f)
                        .graphicsLayer { translationY = if (moving) shift() else offset }
                        .padding(vertical = 4.dp),
                    insideMargin = PaddingValues(0.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth().drawBehind {
                            if (moving) drawRect(colors.primary.copy(alpha = 0.12f))
                        }.padding(start = 14.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            Modifier.weight(1f).pageInteraction(from < 0),
                            verticalAlignment = Alignment.CenterVertically,
                        ) { content(item) }
                        if (items.size > 1) Box(
                            Modifier.size(48.dp).semantics {
                                contentDescription = "调整${label(item)}的位置，第${index + 1}项"
                                customActions = buildList {
                                    if (index > 0) add(CustomAccessibilityAction("上移") { move(index, index - 1); true })
                                    if (index < items.lastIndex) add(CustomAccessibilityAction("下移") { move(index, index + 1); true })
                                }
                            }.clickable(role = Role.Button) { menu = index }
                                .pointerInput(items) {
                                    detectDragGestures(
                                        onDragStart = {
                                            center = items.take(index).sumOf { heights[id(it)] ?: 0 } +
                                                (heights[identifier] ?: 0) / 2f
                                            distance = 0f
                                            pressScroll = scroll.value
                                            from = index
                                        },
                                        onDrag = { change, amount -> change.consume(); distance += amount.y },
                                        onDragCancel = { from = -1 },
                                        onDragEnd = { move(index, target); from = -1 },
                                    )
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Canvas(Modifier.size(18.dp)) {
                                repeat(3) {
                                    val y = size.height * (it + 1) / 4
                                    drawLine(colors.onSurfaceVariantSummary, Offset(0f, y), Offset(size.width, y),
                                        1.7.dp.toPx(), StrokeCap.Round)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
