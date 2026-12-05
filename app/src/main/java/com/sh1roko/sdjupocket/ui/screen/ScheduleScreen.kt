package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sh1roko.sdjupocket.data.model.ScheduleEntry
import com.sh1roko.sdjupocket.data.model.Semester
import com.sh1roko.sdjupocket.ui.component.TopBarAction
import com.sh1roko.sdjupocket.ui.component.cardSurface
import com.sh1roko.sdjupocket.ui.theme.pageBackgroundColor
import com.sh1roko.sdjupocket.ui.util.LocalInkBars
import com.sh1roko.sdjupocket.ui.viewmodel.ScheduleUiState
import com.sh1roko.sdjupocket.ui.viewmodel.ScheduleViewModel
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.time.LocalDate
import java.time.format.DateTimeFormatter

private val TIME_COLUMN_WIDTH = 44.dp
private val MIN_CELL_HEIGHT = 56.dp
private val HEADER_HEIGHT = 44.dp
private val WEEK_LABELS = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")
private val DAY_FORMAT = DateTimeFormatter.ofPattern("M/d")

/**
 * 课表页（M2）：
 * - 顶部周选择显示周次和日期区间，点周次回到本周
 * - HorizontalPager 左右滑动切周（默认 18 教学周）
 * - 网格（周一~周五 + 有课的周末）+ 左侧 5 个节次时间列，格内「课程名 - 教室」
 * - 周六、周日当周没课时整列隐藏，跨节次课程按 span 占多行
 */
@Composable
fun ScheduleScreen(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
    viewModel: ScheduleViewModel = viewModel(),
) {
    val state by viewModel.uiState.collectAsState()
    val totalWeeks = state.totalWeeks.coerceAtLeast(1)
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    var headerHeight by remember { mutableIntStateOf(0) }
    val bars = LocalInkBars.current
    val topInset = contentPadding.calculateTopPadding()
    val bottomInset = contentPadding.calculateBottomPadding()
    val fixedHeaderHeight = with(density) { headerHeight.toDp() }
    val pagerState = rememberPagerState(
        initialPage = (state.currentWeek - 1).coerceIn(0, totalWeeks - 1),
    ) { totalWeeks }

    Box(modifier = modifier.fillMaxSize()) {
        when {
            state.loaded -> {
                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier.fillMaxSize().padding(
                        top = if (bars.top) 0.dp else topInset + fixedHeaderHeight,
                    ),
                ) { page ->
                    WeekGrid(
                        week = page + 1,
                        entries = state.weeks[page + 1].orEmpty(),
                        topPadding = if (bars.top) topInset + fixedHeaderHeight else 0.dp,
                        bottomPadding = bottomInset,
                    )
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
                .padding(top = contentPadding.calculateTopPadding())
                .background(if (bars.top) pageBackgroundColor() else Color.Transparent)
                .onSizeChanged { headerHeight = it.height },
        ) {
        WeekHeader(
            state = state.copy(currentWeek = pagerState.currentPage + 1),
            onPrevPage = {
                scope.launch {
                    pagerState.animateScrollToPage((pagerState.currentPage - 1).coerceIn(0, totalWeeks - 1))
                }
            },
            onNextPage = {
                scope.launch {
                    pagerState.animateScrollToPage((pagerState.currentPage + 1).coerceIn(0, totalWeeks - 1))
                }
            },
            onBackToToday = {
                scope.launch {
                    pagerState.animateScrollToPage(
                        (Semester.weekOf(LocalDate.now()) - 1).coerceIn(0, totalWeeks - 1),
                    )
                }
            },
        )

        // 离线/刷新中的轻量提示（有缓存时不弹错误、不空白）
        val cacheHint = when {
            state.fromCache && state.updatedAt > 0L ->
                "离线数据 · 更新于 " + ScheduleViewModel.formatUpdatedAt(state.updatedAt)
            state.loaded && state.refreshing -> "正在刷新…"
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
private fun WeekHeader(
    state: ScheduleUiState,
    onPrevPage: () -> Unit,
    onNextPage: () -> Unit,
    onBackToToday: () -> Unit,
) {
    val monday = Semester.mondayOf(state.currentWeek)
    val sunday = monday.plusDays(6)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TopBarAction("上周", enabled = state.currentWeek > 1, onClick = onPrevPage)
        Column(
            modifier = Modifier
                .weight(1f)
                .clickable(onClickLabel = "回到本周", role = Role.Button, onClick = onBackToToday),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = "第 " + state.currentWeek + " 周",
                style = MiuixTheme.textStyles.title4,
                color = MiuixTheme.colorScheme.onBackground,
            )
            Text(
                text = monday.format(DAY_FORMAT) + " - " + sunday.format(DAY_FORMAT),
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
        TopBarAction("下周", enabled = state.currentWeek < state.totalWeeks, onClick = onNextPage)
    }
}

@Composable
private fun WeekGrid(week: Int, entries: List<ScheduleEntry>, topPadding: Dp, bottomPadding: Dp) {
    val monday = Semester.mondayOf(week)
    val today = LocalDate.now()
    val byDate = remember(entries) { entries.groupBy { it.date } }
    // 周六、周日没课的周整列收起，其余各列分到更宽的格子
    val dayIndexes = remember(entries, monday) { ScheduleEntry.visibleWeekDays(entries, monday) }
    val colors = MiuixTheme.colorScheme
    val todayShape = RoundedCornerShape(10.dp)

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 6.dp),
    ) {
        // 让网格尽量撑满可视高度（5 节）
        val available = maxHeight - topPadding - bottomPadding - HEADER_HEIGHT
        val cellHeight = (available / ScheduleEntry.TIME_SLOTS.size.toFloat()).coerceIn(MIN_CELL_HEIGHT, 110.dp)

        Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Spacer(Modifier.height(topPadding))
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Spacer(modifier = Modifier.width(TIME_COLUMN_WIDTH))
                for (dayIndex in dayIndexes) {
                    val date = monday.plusDays(dayIndex.toLong())
                    val isToday = date == today
                    Column(
                        modifier = Modifier.weight(1f).padding(horizontal = 2.dp)
                            .clip(todayShape)
                            .background(if (isToday) colors.primary else Color.Transparent)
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
                            text = date.format(DAY_FORMAT),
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

                for (dayIndex in dayIndexes) {
                    val date = monday.plusDays(dayIndex.toLong())
                    val dayEntries = byDate[date.toString()].orEmpty()
                    val bySlot = dayEntries.groupBy { it.slot }
                    val isToday = date == today
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .background(if (isToday) colors.primary.copy(alpha = 0.10f) else Color.Transparent, todayShape),
                    ) {
                        var slot = 1
                        while (slot <= ScheduleEntry.TIME_SLOTS.size) {
                            val entry = bySlot[slot]?.firstOrNull()
                            if (entry != null) {
                                val span = entry.span.coerceIn(1, ScheduleEntry.TIME_SLOTS.size - slot + 1)
                                CourseCell(
                                    entry = entry,
                                    cellHeight = cellHeight,
                                    span = span,
                                    isToday = isToday,
                                )
                                slot += span
                            } else {
                                EmptyCell(cellHeight)
                                slot++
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
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(cellHeight)
            .padding(1.dp)
            .clip(RoundedCornerShape(6.dp))
            .border(0.5.dp, MiuixTheme.colorScheme.outline.copy(alpha = 0.4f), RoundedCornerShape(6.dp)),
    )
}

@Composable
private fun CourseCell(entry: ScheduleEntry, cellHeight: Dp, span: Int, isToday: Boolean) {
    val colors = MiuixTheme.colorScheme
    val shape = RoundedCornerShape(6.dp)
    val fill = lerp(colors.surfaceContainer, colors.primary, if (isToday) 0.26f else 0.14f)
    val titleColor = lerp(colors.onSurface, colors.primary, 0.30f)
    val roomColor = lerp(colors.onSurfaceVariantSummary, colors.primary, 0.24f)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(cellHeight * span)
            .padding(1.dp)
            .cardSurface(fill, shape)
            .border(0.5.dp, colors.primary.copy(alpha = if (isToday) 0.46f else 0.24f), shape)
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
    val parts = place.split(" ")
    return parts.lastOrNull()?.takeIf { it.isNotBlank() } ?: place
}
