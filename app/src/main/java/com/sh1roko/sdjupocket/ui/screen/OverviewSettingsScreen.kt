package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sh1roko.sdjupocket.data.local.OverviewItem
import com.sh1roko.sdjupocket.data.local.OverviewLayout
import com.sh1roko.sdjupocket.ui.component.AppCard
import com.sh1roko.sdjupocket.ui.component.FeatureIcon
import com.sh1roko.sdjupocket.ui.component.InkScaffold
import com.sh1roko.sdjupocket.ui.component.InkScrollPane
import com.sh1roko.sdjupocket.ui.component.TopBarAction
import com.sh1roko.sdjupocket.ui.component.confirmAction
import com.sh1roko.sdjupocket.ui.component.pageWidth
import com.sh1roko.sdjupocket.ui.viewmodel.SettingsViewModel
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Settings
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun OverviewSettingsScreen(onBack: () -> Unit, onManage: () -> Unit, model: SettingsViewModel = viewModel()) {
    val settings by model.settings.collectAsState()
    val modules by com.sh1roko.sdjupocket.di.ServiceLocator.modules.state.collectAsState()
    val layout = settings.overview
    var editing by rememberSaveable { mutableStateOf<OverviewItem?>(null) }
    LaunchedEffect(modules) { if (editing?.let(modules::allows) == false) editing = null }
    editing?.takeIf(modules::allows)?.let { card ->
        OverviewOptionsDialog(
            card, layout.options,
            dismiss = { editing = null },
            save = {
                model.setOverview(layout.copy(options = it))
                editing = null
            },
        )
    }
    val scroll = rememberScrollState()
    val colors = MiuixTheme.colorScheme
    val heights = remember { mutableStateMapOf<OverviewItem, Int>() }
    var dragged by remember { mutableStateOf<OverviewItem?>(null) }
    var center by remember { mutableFloatStateOf(0f) }
    var pressScroll by remember { mutableFloatStateOf(0f) }
    var distance by remember { mutableFloatStateOf(0f) }
    val edge = with(LocalDensity.current) { 44.dp.toPx() }
    val from = layout.order.indexOf(dragged)

    fun destination(): Int {
        var top = 0f
        val y = center + distance + scroll.value - pressScroll
        return layout.order.indexOfFirst {
            top += heights[it] ?: 0
            y < top
        }.takeIf { it >= 0 } ?: layout.order.lastIndex
    }

    val target by remember(layout, dragged) {
        derivedStateOf { if (from < 0) -1 else destination() }
    }
    val defaultLayout = OverviewLayout(options = layout.options)
    InkScaffold(
        title = "自定义概览页",
        onBack = onBack,
        actions = {
            TopBarAction(
                "恢复默认", enabled = dragged == null && layout != defaultLayout,
                onClick = confirmAction("恢复默认布局？", "将恢复卡片的默认顺序和显隐，保留每张卡片的显示设置。", "恢复") {
                    model.setOverview(defaultLayout)
                },
            )
        },
    ) { insets ->
        InkScrollPane(insets, Modifier.pageWidth().padding(horizontal = 16.dp), header = {
            Text(
                "已显示 ${layout.visible.count(modules::allows)} / ${layout.order.size} 张卡片 · 拖动右侧手柄排序",
                style = MiuixTheme.textStyles.footnote1, color = colors.onSurfaceVariantSummary,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 14.dp),
            )
        }) { padding ->
            val covered = with(LocalDensity.current) {
                padding.calculateTopPadding().toPx() + padding.calculateBottomPadding().toPx()
            }
            LaunchedEffect(dragged, covered) {
                if (dragged == null) return@LaunchedEffect
                while (true) {
                    withFrameNanos { }
                    val y = center - pressScroll + distance
                    val change = when {
                        y < edge -> y - edge
                        y > (scroll.viewportSize - covered) - edge -> y - (scroll.viewportSize - covered) + edge
                        else -> 0f
                    }
                    if (change != 0f) scroll.scrollBy(change.coerceIn(-edge, edge) * 0.12f)
                }
            }
            Column(Modifier.verticalScroll(scroll).padding(padding).padding(bottom = 24.dp)) {
                if (layout.order.any { !modules.allows(it) }) {
                    TopBarAction("管理已停用的模块", onClick = onManage)
                }
                layout.order.forEachIndexed { index, card ->
                    key(card) {
                        val checked = card !in layout.hidden
                        val moving = card == dragged
                        val lift = animateFloatAsState(if (moving) 1f else 0f, tween(155), label = "card lift")
                        val step = (heights[dragged] ?: 0).toFloat()
                        val shift = when {
                            index > from && index <= target -> -step
                            index >= target && index < from -> step
                            else -> 0f
                        }
                        val offset by animateFloatAsState(shift, tween(if (dragged == null) 0 else 150), label = "swap")
                        AppCard(
                            modifier = Modifier.fillMaxWidth().onSizeChanged { heights[card] = it.height }
                                .zIndex(if (moving) 1f else 0f)
                                .graphicsLayer {
                                    translationY = if (moving) distance + scroll.value - pressScroll else offset
                                    scaleX = 1f + lift.value * 0.018f
                                    scaleY = scaleX
                                }
                                .padding(vertical = 4.dp),
                            insideMargin = PaddingValues(0.dp),
                        ) {
                            Row(
                                Modifier.fillMaxWidth()
                                    .drawBehind { drawRect(colors.primary.copy(alpha = lift.value * 0.12f)) }
                                    .padding(start = 14.dp, end = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(
                                    Modifier.weight(1f).toggleable(
                                        checked, enabled = dragged == null && modules.allows(card), role = Role.Switch,
                                        onValueChange = { model.setOverview(layout.show(card, it)) },
                                    ).padding(vertical = 14.dp),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    FeatureIcon(card.icon)
                                    val titleColor by animateColorAsState(
                                        if (checked) colors.onSurface else colors.onSurfaceVariantSummary,
                                        tween(170), label = "overview visibility",
                                    )
                                    Text(if (modules.allows(card)) card.title else "${card.title} · 模块已停用", Modifier.weight(1f), color = titleColor)
                                    Switch(checked = checked, enabled = modules.allows(card), onCheckedChange = null)
                                }
                                val customized = layout.options.customized(card)
                                val tint by animateColorAsState(
                                    if (customized) colors.primary else colors.onSurfaceVariantSummary,
                                    tween(180), label = "card options",
                                )
                                Box(
                                    Modifier.size(48.dp).clip(CircleShape)
                                        .clickable(enabled = dragged == null && modules.allows(card), role = Role.Button) { editing = card },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(MiuixIcons.Settings, "设置" + card.title + "卡片", Modifier.size(21.dp), tint = tint)
                                }
                                Box(
                                    Modifier.size(48.dp)
                                        .semantics {
                                            contentDescription = "调整${card.title}的位置"
                                            customActions = buildList {
                                                if (index > 0) add(CustomAccessibilityAction("上移") {
                                                    model.setOverview(layout.move(card, index - 1))
                                                    true
                                                })
                                                if (index < layout.order.lastIndex) add(CustomAccessibilityAction("下移") {
                                                    model.setOverview(layout.move(card, index + 1))
                                                    true
                                                })
                                            }
                                        }
                                        .pointerInput(layout) {
                                            detectDragGestures(
                                                onDragStart = {
                                                    center = layout.order.take(index).sumOf { heights[it] ?: 0 } +
                                                        (heights[card] ?: 0) / 2f
                                                    distance = 0f
                                                    pressScroll = scroll.value.toFloat()
                                                    dragged = card
                                                },
                                                onDrag = { change, amount ->
                                                    change.consume()
                                                    distance += amount.y
                                                },
                                                onDragCancel = { dragged = null },
                                                onDragEnd = {
                                                    model.setOverview(layout.move(card, destination()))
                                                    dragged = null
                                                },
                                            )
                                        },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Canvas(Modifier.size(18.dp)) {
                                        repeat(3) { i ->
                                            val y = size.height * (i + 1) / 4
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
    }
}
