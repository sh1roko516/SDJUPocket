package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sh1roko.sdjupocket.data.model.ScheduleEntry
import com.sh1roko.sdjupocket.data.model.ScheduleIndex
import com.sh1roko.sdjupocket.data.model.Semester
import com.sh1roko.sdjupocket.ui.component.LocalCardStyle
import com.sh1roko.sdjupocket.ui.component.LocalTabSettled
import com.sh1roko.sdjupocket.ui.component.TopBarAction
import com.sh1roko.sdjupocket.ui.theme.pageBackgroundColor
import com.sh1roko.sdjupocket.ui.util.LocalInkBars
import com.sh1roko.sdjupocket.ui.viewmodel.ScheduleViewModel
import java.time.LocalDate
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.basic.ArrowRight
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val MAX_SCHEDULE_WIDTH = 960.dp
private val TIME_COLUMN_WIDTH = 44.dp
private val MIN_CELL_HEIGHT = 56.dp
private val HEADER_HEIGHT = 44.dp
private val WEEK_LABELS = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")
internal val COURSE_RADIUS = 6.dp
private val CELL_SHAPE = RoundedCornerShape(COURSE_RADIUS)

/**
 * 课表页（M2）：
 * - 顶部周选择显示周次和日期区间，点周次打开教学日历
 * - HorizontalPager 左右滑动切周（默认 18 教学周）
 * - 仅为当前周及前后各一周构建网格，翻页不访问网络或数据库
 * - 固定显示周一至周日，跨节次课程按 span 占多行
 */
@Composable
fun ScheduleScreen(
    onOpenCalendar: (Int) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
    viewModel: ScheduleViewModel = viewModel(),
) {
    val state by viewModel.uiState.collectAsState()
    val totalWeeks = state.schedule.totalWeeks
    val density = LocalDensity.current
    var headerHeight by remember { mutableIntStateOf(0) }
    val bars = LocalInkBars.current
    val topInset = contentPadding.calculateTopPadding()
    val bottomInset = contentPadding.calculateBottomPadding()
    val fixedHeaderHeight = with(density) { headerHeight.toDp() }
    val pagerState = rememberPagerState(
        initialPage = (state.currentWeek - 1).coerceIn(0, totalWeeks - 1),
    ) { totalWeeks }
    // A restored pager may still point at the week from before the calendar opened.
    LaunchedEffect(state.requestedWeek) {
        val week = state.requestedWeek ?: return@LaunchedEffect
        pagerState.requestScrollToPage(week.coerceIn(1, totalWeeks) - 1)
        viewModel.requestWeek(null)
    }
    // settledPage can change between a drag and its fling. Wait for the pager to
    // stop before composing the next offscreen grid, unless it is already visible.
    var idlePage by remember(pagerState) { mutableIntStateOf(pagerState.currentPage) }
    LaunchedEffect(pagerState) {
        snapshotFlow { if (pagerState.isScrollInProgress) null else pagerState.currentPage }
            .collect { page -> if (page != null) idlePage = page }
    }
    val center by remember(pagerState) {
        derivedStateOf {
            weekWindowCenter(idlePage, pagerState.currentPage, pagerState.currentPageOffsetFraction)
        }
    }

    // Pager measures beyondViewportPageCount synchronously. During tab entry only
    // measure visible pages, then prepare each neighbour on a separate frame.
    var neighbours by remember(pagerState) { mutableIntStateOf(0) }
    if (state.loaded && neighbours < 2 && LocalTabSettled.current) {
        LaunchedEffect(pagerState) {
            withFrameNanos { }
            neighbours = 1
            // Give input and drawing a frame between the two subcompositions.
            withFrameNanos { }
            withFrameNanos { }
            neighbours = 2
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        when {
            state.loaded -> ScheduleBackdrop {
                HorizontalPager(
                    state = pagerState,
                    beyondViewportPageCount = if (neighbours == 0) 0 else 1,
                    modifier = Modifier.align(Alignment.TopCenter)
                        .widthIn(max = MAX_SCHEDULE_WIDTH)
                        .fillMaxSize()
                        .padding(top = if (bars.top) 0.dp else topInset + fixedHeaderHeight),
                ) { page ->
                    // Pager may also prefetch outside its explicit offscreen pages.
                    val build = shouldBuildWeek(page, center, neighbours) {
                        page == pagerState.currentPage || pagerState.isScrollInProgress
                    }
                    if (build) {
                        WeekGrid(
                            week = page + 1,
                            schedule = state.schedule,
                            topPadding = if (bars.top) topInset + fixedHeaderHeight else 0.dp,
                            bottomPadding = bottomInset,
                        )
                    }
                }
            }
            state.loading -> Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("课表加载中…", style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            }
            else -> Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("暂无课表数据", style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            }
        }
        Column(
            modifier = Modifier.align(Alignment.TopCenter)
                .widthIn(max = MAX_SCHEDULE_WIDTH)
                .padding(top = topInset)
                .background(if (bars.top) pageBackgroundColor() else Color.Transparent)
                .onSizeChanged { headerHeight = it.height },
        ) {
            WeekHeader(pagerState, onOpenCalendar)

            // 离线/刷新中的轻量提示（有缓存时不弹错误、不空白）
            val cacheHint = when {
                state.loaded && state.refreshing -> "正在刷新…"
                state.fromCache && state.updatedAt > 0L ->
                    "离线数据 · 更新于 " + ScheduleViewModel.formatUpdatedAt(state.updatedAt)
                else -> null
            }
            cacheHint?.let { hint ->
                Text(
                    text = hint,
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                )
            }

            state.error?.let { error ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = error,
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.error,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = "重试",
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.primary,
                        modifier = Modifier
                            .clickable { viewModel.load(true) }
                            .padding(start = 12.dp, top = 4.dp, bottom = 4.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun WeekHeader(pagerState: PagerState, onOpenCalendar: (Int) -> Unit) {
    val scope = rememberCoroutineScope()
    val page = pagerState.currentPage
    val week = page + 1
    val monday = Semester.mondayOf(week)
    fun showPage(requested: Int) {
        scope.launch { pagerState.animateScrollToPage(requested.coerceIn(0, pagerState.pageCount - 1)) }
    }
    val sunday = monday.plusDays(6)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TopBarAction("上周", enabled = week > 1) { showPage(page - 1) }
        Column(
            modifier = Modifier
                .weight(1f)
                .clickable(onClickLabel = "打开教学日历", role = Role.Button) { onOpenCalendar(week) }
                .heightIn(min = 48.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "第 $week 周",
                    style = MiuixTheme.textStyles.title4,
                    color = MiuixTheme.colorScheme.onBackground,
                )
                Icon(
                    imageVector = MiuixIcons.Basic.ArrowRight,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp).rotate(90f),
                    tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
            Text(
                text = monday.format(DAY_FORMAT) + " - " + sunday.format(DAY_FORMAT),
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
        TopBarAction("下周", enabled = week < pagerState.pageCount) { showPage(page + 1) }
    }
}

@Composable
private fun WeekGrid(week: Int, schedule: ScheduleIndex, topPadding: Dp, bottomPadding: Dp) {
    val days = remember(week, schedule) { schedule.weekDays(week) }
    val today = LocalDate.now()
    val colors = MiuixTheme.colorScheme
    val todayShape = RoundedCornerShape(10.dp)

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 6.dp),
    ) {
        // 让网格尽量撑满可视高度（5 节）
        val available = maxHeight - topPadding - bottomPadding - HEADER_HEIGHT
        val cellHeight = with(LocalDensity.current) {
            (available / ScheduleEntry.TIME_SLOTS.size.toFloat()).coerceIn(MIN_CELL_HEIGHT, 110.dp).roundToPx().toDp()
        }
        val dayWidth = with(LocalDensity.current) {
            ((constraints.maxWidth - TIME_COLUMN_WIDTH.roundToPx()).coerceAtLeast(0) / days.size).toDp()
        }

        Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Spacer(Modifier.height(topPadding))
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Spacer(modifier = Modifier.width(TIME_COLUMN_WIDTH))
                for ((dayIndex, day) in days.withIndex()) {
                    val isToday = day.date == today
                    Column(
                        modifier = Modifier.width(dayWidth).padding(horizontal = 2.dp)
                            .background(if (isToday) colors.primary else Color.Transparent, todayShape)
                            .heightIn(min = HEADER_HEIGHT).padding(vertical = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            text = if (isToday) "今天" else WEEK_LABELS[dayIndex],
                            style = MiuixTheme.textStyles.footnote2,
                            fontWeight = if (isToday) FontWeight.Bold else FontWeight.Normal,
                            color = if (isToday) colors.onPrimary else colors.onSurfaceVariantSummary,
                        )
                        Text(
                            text = day.label,
                            style = MiuixTheme.textStyles.footnote2,
                            color = if (isToday) colors.onPrimary else colors.onSurfaceVariantSummary,
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(4.dp))

            Row(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.width(TIME_COLUMN_WIDTH)) {
                    ScheduleEntry.TIME_SLOTS.forEachIndexed { index, slot ->
                        Column(
                            modifier = Modifier.height(cellHeight),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Text(
                                text = "第" + (index + 1) + "节",
                                style = MiuixTheme.textStyles.footnote2,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            )
                            Text(
                                text = slot.first,
                                fontSize = 9.sp,
                                color = MiuixTheme.colorScheme.onSurfaceVariantActions,
                            )
                            Text(
                                text = slot.second,
                                fontSize = 9.sp,
                                color = MiuixTheme.colorScheme.onSurfaceVariantActions,
                            )
                        }
                    }
                }

                Box {
                    CourseBlur(days)
                    Row {
                        for (day in days) {
                            val isToday = day.date == today
                            Column(
                                modifier = Modifier.width(dayWidth)
                                    .background(if (isToday) colors.primary.copy(alpha = 0.10f) else Color.Transparent, todayShape),
                            ) {
                                for (cell in day.cells) {
                                    if (cell.entry == null) EmptyCell(cellHeight)
                                    else CourseCell(cell.entry, cellHeight, cell.span, isToday)
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(bottomPadding))
        }
    }
}

@Composable
private fun EmptyCell(cellHeight: Dp) {
    Spacer(
        modifier = Modifier
            .fillMaxWidth()
            .height(cellHeight)
            .padding(1.dp)
            .border(0.5.dp, MiuixTheme.colorScheme.outline.copy(alpha = 0.4f), CELL_SHAPE),
    )
}

@Composable
private fun CourseCell(entry: ScheduleEntry, cellHeight: Dp, span: Int, isToday: Boolean) {
    val colors = MiuixTheme.colorScheme
    val fill = lerp(colors.surfaceContainer, colors.primary, if (isToday) 0.26f else 0.14f)
    val titleColor = lerp(colors.onSurface, colors.primary, 0.30f)
    val roomColor = lerp(colors.onSurfaceVariantSummary, colors.primary, 0.24f)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(cellHeight * span)
            .padding(1.dp)
            .background(fill.copy(alpha = LocalCardStyle.current.opacity), CELL_SHAPE)
            .border(0.5.dp, colors.primary.copy(alpha = if (isToday) 0.46f else 0.24f), CELL_SHAPE)
            .padding(horizontal = 2.dp, vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = entry.name,
            fontSize = 10.sp,
            color = titleColor,
            textAlign = TextAlign.Center,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
        if (entry.place.isNotEmpty()) {
            Text(
                text = shortPlace(entry.place),
                fontSize = 8.sp,
                color = roomColor,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 地点通常形如「临港校区 D教 D教102」，格子里只留最后一段 */
private fun shortPlace(place: String): String {
    return place.substringAfterLast(' ').ifBlank { place }
}
