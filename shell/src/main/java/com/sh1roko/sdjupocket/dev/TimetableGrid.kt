package com.sh1roko.sdjupocket.dev

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.layout.layout
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sh1roko.sdjupocket.platform.runtime.PageNode
import com.sh1roko.sdjupocket.ui.component.LoadingHint
import com.sh1roko.sdjupocket.ui.component.LocalCardStyle
import com.sh1roko.sdjupocket.ui.component.TopBarAction
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.basic.ArrowRight
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.ceil

private val TimeColumn = 44.dp
private val DayHeader = 44.dp
private val TodayShape = RoundedCornerShape(10.dp)
private val DayNames = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")

/**
 * A plugin publishes one week at a time. Only the committed page has clickable cells.
 * Moving the pager is a preview until it settles, including when a drag is cancelled.
 */
@Composable
internal fun TimetableGrid(
    node: PageNode.Grid,
    pager: PageNode.Pager,
    neighbours: PagerWindow,
    action: ((String) -> Unit)?,
    change: ((String) -> Unit)?,
    modifier: Modifier = Modifier,
    feedback: @Composable () -> Unit = {},
) = key(pager, node) {
    val current = if (pager.index == 1) 0 else 1
    val count = current + if (pager.index == pager.count) 1 else 2
    // Never restore a swipe from a different frame after rotation or process recreation.
    val scroll = remember { PagerState(currentPage = current, pageCount = { count }) }
    val scope = rememberCoroutineScope()
    val send by rememberUpdatedState(change)
    var pending by remember { mutableStateOf(false) }
    LaunchedEffect(scroll) {
        // Capture the handler at drag start. Never send an old gesture to a replacement frame.
        var started = false
        var navigate = send
        snapshotFlow { if (scroll.isScrollInProgress) null else scroll.currentPage }.collect { page ->
            if (page == null) {
                started = true
                navigate = send
            } else if (page != current && !pending) {
                pending = true
                (if (started) navigate else send)?.invoke(if (page < current) "previous" else "next")
            } else started = false
        }
    }
    // Failed, ignored, and rejected events keep the original frame. Return to its actual data.
    LaunchedEffect(pending, change != null) {
        if (pending && change != null) {
            withFrameNanos { }
            scroll.scrollToPage(current)
            pending = false
        }
    }

    Box(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 960.dp).fillMaxSize()) {
            val enabled = change != null && !pending && !scroll.isScrollInProgress && scroll.currentPage == current
            val previous = neighbours[pager.index - 1]
            val next = neighbours[pager.index + 1]
            fun adjacent(page: Int) = when {
                page < current -> previous
                page > current -> next
                else -> null
            }
            WeekSelector(adjacent(scroll.currentPage)?.pager ?: pager, enabled) { step ->
                if (step == 0) change?.invoke("open")
                else scope.launch { scroll.animateScrollToPage(current + step) }
            }
            // Keep the grid height steady but never show another week's error or timestamp.
            Box(Modifier.layout { measurable, constraints ->
                val content = measurable.measure(constraints)
                layout(content.width, content.height) {
                    if (scroll.currentPage == current) content.place(0, 0)
                }
            }) { feedback() }
            HorizontalPager(
                state = scroll, userScrollEnabled = change != null && !pending,
                beyondViewportPageCount = if (previous != null || next != null) 1 else 0,
                modifier = Modifier.fillMaxWidth().weight(1f),
            ) { page ->
                val preview = adjacent(page)
                when {
                    page == current -> TimetableCells(node, action)
                    preview != null -> Box(Modifier.fillMaxSize().clearAndSetSemantics {}) {
                        TimetableCells(preview.grid, null)
                    }
                    else -> WeekPreview(node, pager.index + page - current, pending)
                }
            }
        }
    }
}

/** Preserve the grid silhouette during a swipe. No stale dates or lessons cross a week boundary. */
@Composable
private fun WeekPreview(node: PageNode.Grid, week: Int, loading: Boolean) {
    val skeleton = remember(node) {
        node.copy(
            columns = node.columns.mapIndexed { index, label ->
                if (index == node.activeColumn) DayNames[index] else label.substringBefore(" / ")
            },
            cells = emptyList(), empty = false, activeColumn = null,
        )
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Box(Modifier.clearAndSetSemantics {}) { TimetableCells(skeleton, null) }
        val chip = Modifier.background(MiuixTheme.colorScheme.surfaceContainer, RoundedCornerShape(14.dp))
            .padding(horizontal = 16.dp, vertical = 12.dp)
        if (loading) LoadingHint("正在读取第 ${week} 周课表", chip)
        else Text("第 $week 周", modifier = chip, style = MiuixTheme.textStyles.footnote1)
    }
}

@Composable
private fun WeekSelector(pager: PageNode.Pager, enabled: Boolean, navigate: (Int) -> Unit) {
    val colors = MiuixTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TopBarAction("上周", enabled && pager.index > 1) { navigate(-1) }
        Column(
            modifier = Modifier.weight(1f)
                .clickable(enabled, onClickLabel = "打开教学日历", role = Role.Button) { navigate(0) }
                .heightIn(min = 48.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    pager.label, style = MiuixTheme.textStyles.title4, color = colors.onBackground,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Icon(
                    MiuixIcons.Basic.ArrowRight, null, Modifier.size(14.dp).rotate(90f),
                    tint = colors.onSurfaceVariantSummary,
                )
            }
            if (pager.hint.isNotEmpty()) Text(
                pager.hint, style = MiuixTheme.textStyles.footnote2, textAlign = TextAlign.Center,
                color = colors.onSurfaceVariantSummary, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
        TopBarAction("下周", enabled && pager.index < pager.count) { navigate(1) }
    }
}

private data class Slot(val row: Int, val cell: PageNode.Grid.Cell?) {
    val span get() = cell?.span ?: 1
}

/** Keep one hit target per spanning cell, and one for every empty time slot. */
private fun PageNode.Grid.slots(): List<List<Slot>> {
    val anchors = cells.associateBy { it.row * columns.size + it.col }
    return columns.indices.map { col ->
        buildList {
            var row = 0
            while (row < rows.size) {
                val entry = Slot(row, anchors[row * columns.size + col])
                add(entry)
                row += entry.span
            }
        }
    }
}

@Composable
private fun TimetableCells(node: PageNode.Grid, action: ((String) -> Unit)?) {
    val columns = remember(node) { node.slots() }
    val colors = MiuixTheme.colorScheme
    val opacity = LocalCardStyle.current.opacity
    BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 6.dp)) {
        val density = LocalDensity.current
        // Round only once so borders, merged courses and empty cell targets share pixel edges.
        val dayWidth = with(density) {
            ((constraints.maxWidth - TimeColumn.roundToPx()).coerceAtLeast(0) / columns.size).toDp()
        }
        val rowHeight = with(density) {
            maxOf(56.dp, 56.sp.toDp(), ((maxHeight - DayHeader - 4.dp) / node.rows.size.toFloat()).coerceAtMost(110.dp))
                .roundToPx().toDp()
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.width(TimeColumn))
                for ((col, name) in node.columns.withIndex()) {
                    val today = node.activeColumn == col
                    val ink = if (today) colors.onPrimary else colors.onSurfaceVariantSummary
                    Column(
                        Modifier.width(dayWidth).padding(horizontal = 2.dp)
                            .background(if (today) colors.primary else Color.Transparent, TodayShape)
                            .heightIn(min = DayHeader).padding(vertical = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            if (today) "今天" else name.substringBefore(" / "),
                            style = MiuixTheme.textStyles.footnote2, color = ink,
                            fontWeight = if (today) FontWeight.Bold else FontWeight.Normal,
                        )
                        if (" / " in name) Text(
                            name.substringAfter(" / "), style = MiuixTheme.textStyles.footnote2, color = ink,
                        )
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            Row(Modifier.fillMaxWidth()) {
                Column(Modifier.width(TimeColumn)) {
                    for ((row, title) in node.rows.withIndex()) {
                        Column(
                            Modifier.fillMaxWidth().height(rowHeight),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Text(
                                "第${row + 1}节", style = MiuixTheme.textStyles.footnote2,
                                color = colors.onSurfaceVariantSummary,
                            )
                            if (title.isNotEmpty() && title != (row + 1).toString()) {
                                for (time in title.split('-', limit = 2)) Text(
                                    time, fontSize = 9.sp, color = colors.onSurfaceVariantActions,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
                for ((col, slots) in columns.withIndex()) {
                    val today = node.activeColumn == col
                    val tint = lerp(colors.surfaceContainer, colors.primary, if (today) .26f else .14f)
                    val track = Modifier.width(dayWidth)
                        .background(if (today) colors.primary.copy(alpha = .10f) else Color.Transparent, TodayShape)
                        .slotBorders(slots, node.rows.size, today, tint.copy(alpha = opacity))
                    if (!node.empty && slots.all { it.cell == null }) {
                        Spacer(track.height(rowHeight * node.rows.size))
                        continue
                    }
                    Column(track) {
                        for ((row, cell) in slots) {
                            val target = Modifier.fillMaxWidth().height(rowHeight * (cell?.span ?: 1))
                                .semantics {
                                    contentDescription = "${node.columns[col]} 第${row + 1}节 " +
                                        (cell?.label ?: "添加课程")
                                }
                                .clickable(enabled = action != null && (cell?.enabled ?: node.empty), role = Role.Button) {
                                    action?.invoke("$row,$col")
                                }
                            if (cell == null) Spacer(target)
                            else TimetableCell(cell, target.padding(
                                horizontal = if (dayWidth < 46.dp) 1.dp else 3.dp, vertical = 3.dp,
                            ))
                        }
                    }
                }
            }
        }
    }
}

/** One draw layer per day, with no per-cell strokes or clipping layers. */
@Composable
private fun Modifier.slotBorders(slots: List<Slot>, rows: Int, today: Boolean, fill: Color): Modifier {
    val colors = MiuixTheme.colorScheme
    val outline = colors.primary.copy(alpha = if (today) .46f else .24f)
    val empty = colors.outline.copy(alpha = .4f)
    return drawWithCache {
        val gap = 1.dp.roundToPx().toFloat()
        val stroke = Stroke(ceil(.5.dp.toPx()))
        val inset = stroke.width / 2f
        val radius = 6.dp.toPx()
        val height = size.height / rows
        val width = size.width - gap * 2
        onDrawBehind {
            if (width <= stroke.width) return@onDrawBehind
            for (slot in slots) {
                val y = slot.row * height + gap
                val h = slot.span * height - gap * 2
                if (slot.cell != null) drawRoundRect(fill, Offset(gap, y), Size(width, h), CornerRadius(radius))
                drawRoundRect(
                    if (slot.cell == null) empty else outline,
                    Offset(gap + inset, y + inset),
                    Size(width - stroke.width, h - stroke.width),
                    CornerRadius(radius - inset),
                    style = stroke,
                )
            }
        }
    }
}

@Composable
private fun TimetableCell(cell: PageNode.Grid.Cell, modifier: Modifier) {
    val colors = MiuixTheme.colorScheme
    Column(
        modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            cell.label, fontSize = 10.sp, color = lerp(colors.onSurface, colors.primary, .30f),
            textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis,
        )
        if (cell.badge.isNotEmpty()) Text(
            cell.badge, fontSize = 9.sp, color = colors.primary, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        if (cell.hint.isNotEmpty()) Text(
            cell.hint, fontSize = 8.sp, color = lerp(colors.onSurfaceVariantSummary, colors.primary, .24f),
            textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}
