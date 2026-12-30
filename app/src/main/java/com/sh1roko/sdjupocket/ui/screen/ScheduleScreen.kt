package com.sh1roko.sdjupocket.ui.screen

import com.sh1roko.sdjupocket.data.model.ScheduleOrigin
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.offset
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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sh1roko.sdjupocket.ui.component.CardFinish
import com.sh1roko.sdjupocket.data.model.ScheduleEntry
import com.sh1roko.sdjupocket.data.model.ScheduleIndex
import com.sh1roko.sdjupocket.data.model.ScheduleRules
import com.sh1roko.sdjupocket.data.model.Semester
import com.sh1roko.sdjupocket.data.model.SchoolCalendar
import com.sh1roko.sdjupocket.ui.component.LoadingHint
import com.sh1roko.sdjupocket.ui.component.LocalCardStyle
import com.sh1roko.sdjupocket.ui.component.LocalTabSettled
import com.sh1roko.sdjupocket.ui.component.TopBarAction
import com.sh1roko.sdjupocket.ui.component.busyShine
import com.sh1roko.sdjupocket.ui.component.rememberCampusClock
import com.sh1roko.sdjupocket.ui.component.resultEntrance
import com.sh1roko.sdjupocket.ui.theme.pageBackgroundColor
import com.sh1roko.sdjupocket.ui.util.LocalInkBars
import com.sh1roko.sdjupocket.ui.viewmodel.ScheduleViewModel
import java.time.LocalDate
import kotlin.math.ceil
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

/**
 * 课表页（M2）：
 * - 顶部周选择显示周次和日期区间，点周次打开教学日历
 * - HorizontalPager 左右滑动切周（按教务教学周计算）
 * - 仅为当前周及前后各一周构建网格，翻页不访问网络或数据库
 * - 固定显示周一至周日，跨节次课程按 span 占多行
 */
@Composable
fun ScheduleScreen(
    onOpenCalendar: () -> Unit,
    onOpenCell: (String) -> Unit,
    onOpenSources: () -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
    viewModel: ScheduleViewModel = viewModel(),
    active: Boolean = true,
) {
    LaunchedEffect(viewModel, active) { if (active) viewModel.openSelected() }
    val state by viewModel.uiState.collectAsState()
    if (state.locating) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) { LoadingHint("正在定位教学周") }
        return
    }
    val clock = rememberCampusClock(active)
    val school = state.calendar
    val today by remember(clock, school) {
        derivedStateOf { clock.value.atZone(school.zone).toLocalDate() }
    }
    val totalWeeks = state.totalWeeks
    val showGrid = state.rulesReady && state.loaded
    val waitingAtEntry = remember(state.term) { !showGrid }
    val density = LocalDensity.current
    var headerHeight by remember { mutableIntStateOf(0) }
    val bars = LocalInkBars.current
    val topInset = contentPadding.calculateTopPadding()
    val bottomInset = contentPadding.calculateBottomPadding()
    val fixedHeaderHeight = with(density) { headerHeight.toDp() }
    val term = state.term
    val origins = state.origins
    val weekRequest = state.weekRequest?.takeIf { showGrid }
    val pagerState = key(term, origins, state.loaded) {
        val initialWeek = remember { weekRequest?.week ?: viewModel.visibleWeek }
        rememberPagerState(initialPage = initialWeek.coerceIn(1, totalWeeks) - 1) { totalWeeks }
    }
    // Only consume the request represented by this frame. A later selection must survive.
    LaunchedEffect(pagerState, term, weekRequest, totalWeeks) {
        if (weekRequest == null) return@LaunchedEffect
        val target = viewModel.takeWeekRequest(term, weekRequest, totalWeeks) ?: return@LaunchedEffect
        pagerState.requestScrollToPage(target - 1)
    }
    // settledPage can change between a drag and its fling. Wait for the pager to
    // stop before composing the next offscreen grid, unless it is already visible.
    var idlePage by remember(pagerState) { mutableIntStateOf(pagerState.currentPage) }
    LaunchedEffect(pagerState, active, totalWeeks) {
        snapshotFlow { if (pagerState.isScrollInProgress) null else pagerState.currentPage }
            .collect { page ->
                if (page != null) idlePage = page
                if (active) viewModel.onPageChanged(term, totalWeeks, page)
            }
    }
    val center by remember(pagerState) {
        derivedStateOf {
            weekWindowCenter(idlePage, pagerState.currentPage, pagerState.currentPageOffsetFraction)
        }
    }

    // Pager measures beyondViewportPageCount synchronously. During tab entry only
    // measure visible pages, then prepare each neighbour on a separate frame.
    var neighbours by remember(pagerState) { mutableIntStateOf(0) }
    if (showGrid && neighbours < 2 && LocalTabSettled.current) {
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
            // Avoid building a full grid at the wrong height on the first slide frame.
            showGrid && headerHeight == 0 && !LocalTabSettled.current -> Unit
            showGrid -> ScheduleBackdrop {
                HorizontalPager(
                    state = pagerState,
                    beyondViewportPageCount = if (neighbours == 0) 0 else 1,
                    modifier = Modifier.align(Alignment.TopCenter)
                        .widthIn(max = MAX_SCHEDULE_WIDTH)
                        .fillMaxSize()
                        .then(if (waitingAtEntry) Modifier.resultEntrance(rise = 0.dp) else Modifier)
                        .padding(top = if (bars.top) 0.dp else topInset + fixedHeaderHeight),
                ) { page ->
                    // Pager may also prefetch outside its explicit offscreen pages.
                    val build = shouldBuildWeek(page, center, neighbours) {
                        page == pagerState.currentPage || pagerState.isScrollInProgress
                    }
                    if (build) {
                        WeekGrid(
                            week = page + 1,
                            today = today,
                            schedule = state.schedule,
                            rules = state.rules,
                            onOpenCell = onOpenCell,
                            topPadding = if (bars.top) topInset + fixedHeaderHeight else 0.dp,
                            bottomPadding = bottomInset,
                        )
                    }
                }
            }
            !state.needsSource && state.rulesError == null && (!state.rulesReady || state.refreshing) -> Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                LoadingHint("正在读取课表")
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
            ScheduleViewNotice()
            if (state.loaded) {
                val label = if (term.startYear == school.current(today).startYear) term.label
                    else "${term.startYear}–${term.startYear + 1} ${term.label}"
                WeekHeader(pagerState, state.semester, label, onOpenCalendar)
            } else {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    TopBarAction("${state.term.label} · 教学日历 ▾", onClick = onOpenCalendar)
                }
            }

            // 离线/刷新中的轻量提示（有缓存时不弹错误、不空白）
            val schoolCache = state.fromCache && state.hasSchoolData && state.updatedAt > 0L
            val cacheHint = when {
                !state.loaded -> null
                origins.size > 1 -> origins.sourceLabel() + when {
                    state.refreshing -> " · 正在刷新…"
                    state.includesSchool && !state.hasSchoolData && state.error == null -> " · 教务暂无缓存"
                    schoolCache -> " · 教务缓存 " + formatScheduleTime(state.updatedAt, school.zone)
                    else -> ""
                }
                state.refreshing -> "正在刷新…"
                state.origin == ScheduleOrigin.MANUAL -> "手动课表 · 点击空白格添加课程"
                state.origin.imported -> "${state.origin.title} · 课程详情中可查看实际时间"
                schoolCache -> "离线数据 · 更新于 " + formatScheduleTime(state.updatedAt, school.zone)
                else -> null
            }
            cacheHint?.let { hint ->
                Text(
                    text = hint,
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp).busyShine(state.refreshing),
                )
            }

            // Initial cache reads can have only the local layers. Wait for the school request before offering a retry.
            val loadError = state.error?.takeUnless { state.loaded && state.refreshing }
            (state.rulesError ?: loadError)?.let { error ->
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
                    if (state.needsSource) {
                        TopBarAction("选择来源", enabled = active, onClick = onOpenSources)
                    } else {
                        TopBarAction("重试", enabled = !state.loading && !state.refreshing) { viewModel.load(true) }
                    }
                }
            }
        }
    }
}

@Composable
private fun WeekHeader(
    pagerState: PagerState, semester: Semester, termLabel: String, onOpenCalendar: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val page = pagerState.currentPage
    val week = page + 1
    val monday = semester.mondayOf(week)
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
                .clickable(onClickLabel = "打开教学日历", role = Role.Button, onClick = onOpenCalendar)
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
                text = "$termLabel · " + monday.format(DAY_FORMAT) + " - " + sunday.format(DAY_FORMAT),
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
        TopBarAction("下周", enabled = week < pagerState.pageCount) { showPage(page + 1) }
    }
}

/** Mark a non-standard weekend without changing the familiar Monday–Sunday timetable. */
@Composable
internal fun weekdayHeaderColor(school: SchoolCalendar, weekday: Int): Color {
    val colors = MiuixTheme.colorScheme
    return if (weekday in school.weekends && school.weekends != SchoolCalendar.Legacy.weekends) colors.primary
    else colors.onSurfaceVariantSummary
}

@Composable
private fun WeekGrid(
    week: Int, today: LocalDate, schedule: ScheduleIndex, rules: ScheduleRules,
    onOpenCell: (String) -> Unit, topPadding: Dp, bottomPadding: Dp,
) {
    val slots = schedule.calendar.slots
    val days = remember(week, schedule, rules) { schedule.weekDays(week, rules) }
    val colors = MiuixTheme.colorScheme
    val todayShape = RoundedCornerShape(10.dp)

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 6.dp),
    ) {
        // 按当前校区的节次分配可视高度，较长课表可纵向滚动
        val available = maxHeight - topPadding - bottomPadding - HEADER_HEIGHT
        val cellHeight = with(LocalDensity.current) {
            (available / slots.size.toFloat()).coerceIn(MIN_CELL_HEIGHT, 110.dp).roundToPx().toDp()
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
                            color = if (isToday) colors.onPrimary else weekdayHeaderColor(schedule.calendar, day.date.dayOfWeek.value),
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
                    slots.forEachIndexed { index, slot ->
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
                    CourseBlur(days, slots.size)
                    val style = LocalCardStyle.current
                    val liquid = style.effect == CardFinish.Liquid && style.blurRadius != null
                    Row {
                        for (day in days) {
                            val isToday = day.date == today
                            val tint = lerp(colors.surfaceContainer, colors.primary, if (isToday) 0.26f else 0.14f)
                                .copy(alpha = style.opacity)
                            Box(
                                modifier = Modifier.width(dayWidth)
                                    .height(cellHeight * slots.size)
                                    .background(if (isToday) colors.primary.copy(alpha = 0.10f) else Color.Transparent, todayShape)
                                    .courseGrid(day.cells, slots.size, isToday, if (liquid) null else tint),
                            ) {
                                for (cell in day.cells) {
                                    val entry = cell.entry
                                    val tile = Modifier.offset(y = cellHeight * (cell.slot - 1))
                                        .fillMaxWidth().height(cellHeight * cell.span)
                                        .then(if (liquid && entry != null) Modifier.courseLens(tint) else Modifier)
                                        .semantics {
                                            contentDescription = "${day.label} 第${cell.slot}节 " +
                                                (entry?.name ?: "添加课程")
                                        }
                                        .clickable(role = Role.Button) {
                                            val action = if (entry == null) "add" else "details"
                                            onOpenCell("${day.date}/${cell.slot}/$action")
                                        }
                                    if (entry == null) Spacer(tile)
                                    else CourseCell(entry, slots[entry.slot - 1].first, cell.entries.size, tile)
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

// One drawing node per day. Keep the same pixel grid as CourseBlur, including
// multi-slot courses, without measuring empty cells or allocating per-cell borders.
@Composable
private fun Modifier.courseGrid(cells: List<ScheduleCell>, slotCount: Int, isToday: Boolean, fill: Color?): Modifier {
    val colors = MiuixTheme.colorScheme
    val outline = colors.primary.copy(alpha = if (isToday) 0.46f else 0.24f)
    val empty = colors.outline.copy(alpha = 0.4f)
    return drawWithCache {
        val gap = 1.dp.roundToPx().toFloat()
        val stroke = Stroke(ceil(0.5.dp.toPx()))
        val inset = stroke.width / 2f
        val radius = COURSE_RADIUS.toPx()
        val height = size.height / slotCount
        val width = size.width - gap * 2f
        onDrawBehind {
            if (width <= stroke.width) return@onDrawBehind
            for (cell in cells) {
                val y = (cell.slot - 1) * height + gap
                val h = cell.span * height - gap * 2f
                if (cell.entry != null && fill != null) {
                    drawRoundRect(fill, Offset(gap, y), Size(width, h), CornerRadius(radius))
                }
                drawRoundRect(
                    color = if (cell.entry == null) empty else outline,
                    topLeft = Offset(gap + inset, y + inset),
                    size = Size(width - stroke.width, h - stroke.width),
                    cornerRadius = CornerRadius(radius - inset),
                    style = stroke,
                )
            }
        }
    }
}

@Composable
private fun CourseCell(entry: ScheduleEntry, scheduledStart: String, count: Int, modifier: Modifier) {
    val colors = MiuixTheme.colorScheme
    val titleColor = lerp(colors.onSurface, colors.primary, 0.30f)
    val roomColor = lerp(colors.onSurfaceVariantSummary, colors.primary, 0.24f)
    Column(
        modifier = modifier.fillMaxWidth().padding(3.dp),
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
        if (entry.startTime != scheduledStart) {
            Text(entry.startTime, fontSize = 9.sp, color = titleColor, maxLines = 1)
        }
        if (count > 1 || entry.customId != null) {
            Text(if (count > 1) "共${count}次" else "自定义", fontSize = 9.sp, color = colors.primary)
        }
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
