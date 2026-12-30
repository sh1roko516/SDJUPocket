package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.sh1roko.sdjupocket.data.model.AcademicTerm
import com.sh1roko.sdjupocket.data.model.SchoolCalendar
import com.sh1roko.sdjupocket.ui.component.AppCard
import com.sh1roko.sdjupocket.ui.component.InkScaffold
import com.sh1roko.sdjupocket.ui.component.InkScrollPane
import com.sh1roko.sdjupocket.ui.component.QueryPlaceholder
import com.sh1roko.sdjupocket.ui.component.TopBarAction
import com.sh1roko.sdjupocket.ui.component.TopBarMenu
import com.sh1roko.sdjupocket.ui.component.busyShine
import com.sh1roko.sdjupocket.ui.component.pageInteraction
import com.sh1roko.sdjupocket.ui.component.rememberCampusClock
import com.sh1roko.sdjupocket.ui.viewmodel.ScheduleUiState
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.basic.ArrowRight
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val spokenDate = DateTimeFormatter.ofPattern("yyyy年M月d日")
private val columnLabels = listOf("周次", "一", "二", "三", "四", "五", "六", "日")

@Composable
internal fun ScheduleCalendarScreen(
    state: ScheduleUiState,
    active: Boolean,
    selectedWeek: Int,
    onSelectTerm: (AcademicTerm) -> Unit,
    onOpenSources: () -> Unit,
    retry: () -> Unit,
    onBack: () -> Unit,
    onSelectWeek: (Int) -> Unit,
) {
    val clock = rememberCampusClock(active, tickMillis = 60_000L)
    val school = state.calendar
    val today by remember(clock, school) {
        derivedStateOf { clock.value.atZone(school.zone).toLocalDate() }
    }
    val semester = state.semester
    val thisWeek = semester.weekOf(today)
    val year = state.term.startYear
    InkScaffold(
        title = "教学日历",
        onBack = onBack,
        actions = {
            TermMenu(school, state.term, today, state.cachedTermKeys, onSelectTerm)
        },
    ) { insets ->
        InkScrollPane(
            insets,
            Modifier.wrapContentWidth(Alignment.CenterHorizontally).widthIn(max = 600.dp).fillMaxWidth().padding(horizontal = 12.dp),
            header = {
                val status = when {
                    !state.loaded -> ""
                    state.refreshing -> " · 更新中"
                    state.rulesError != null && state.combined != null -> " · 教务规则不可用"
                    state.includesSchool && !state.hasSchoolData -> " · 教务暂无缓存"
                    state.fromCache && state.hasSchoolData -> " · 教务缓存"
                    else -> ""
                }
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                            .clickable(enabled = active, role = Role.Button, onClickLabel = "管理课表来源", onClick = onOpenSources)
                            .heightIn(min = 48.dp).padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = if (state.loaded) "课表来源 · ${state.origins.sourceLabel()}" else "课表来源",
                                style = MiuixTheme.textStyles.footnote1,
                                color = MiuixTheme.colorScheme.primary,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            Icon(MiuixIcons.Basic.ArrowRight, null, Modifier.size(14.dp), tint = MiuixTheme.colorScheme.primary)
                        }
                        Text(
                            text = "$year–${year + 1} 学年" +
                                if (state.loaded) " · 共 ${state.totalWeeks} 周$status" else "",
                            style = MiuixTheme.textStyles.footnote2,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            modifier = Modifier.busyShine(state.loaded && state.refreshing),
                        )
                    }
                    if (state.loaded && thisWeek in 1..state.totalWeeks) {
                        TopBarAction("回到本周") { onSelectWeek(thisWeek) }
                    }
                }
            },
        ) { padding ->
            AnimatedContent(
                targetState = state,
                contentKey = { Triple(it.term, it.origins to it.sourceRevision, it.loaded && it.rulesReady) },
                transitionSpec = { fadeIn(tween(180, 55)) togetherWith fadeOut(tween(115)) },
                label = "calendar term",
            ) { shown ->
                val current = active && shown.term == state.term && shown.loaded == state.loaded &&
                    shown.rulesReady == state.rulesReady && shown.origins == state.origins && shown.sourceRevision == state.sourceRevision
                Box(Modifier.fillMaxSize().pageInteraction(current)) {
                    if (shown.loaded && shown.rulesReady) {
                        CalendarMonths(shown, selectedWeek, today, padding, onSelectWeek)
                    } else if (shown.error == null && shown.rulesError == null) {
                        QueryPlaceholder("正在读取${shown.term.label}课表…", Modifier.padding(padding))
                    } else {
                        AppCard(Modifier.fillMaxWidth().padding(padding), insideMargin = PaddingValues(16.dp)) {
                            Text(shown.rulesError ?: shown.error.orEmpty())
                            if (shown.needsSource) TopBarAction("选择来源", onClick = onOpenSources)
                            else TopBarAction("重试", onClick = retry)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TermMenu(
    school: SchoolCalendar, selected: AcademicTerm, today: LocalDate,
    cachedKeys: List<String>, onSelect: (AcademicTerm) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    var height by remember { mutableIntStateOf(0) }
    val angle by animateFloatAsState(if (expanded) -90f else 90f, label = "term menu arrow")
    val colors = MiuixTheme.colorScheme
    Box(Modifier.onSizeChanged { height = it.height }) {
        Row(
            Modifier
                .clickable(role = Role.DropdownList, onClickLabel = "切换学期") { expanded = true }
                .semantics { stateDescription = if (expanded) "已展开" else "已收起" }
                .heightIn(min = 48.dp)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(selected.label, color = colors.primary, style = MiuixTheme.textStyles.footnote1, maxLines = 1)
            Icon(MiuixIcons.Basic.ArrowRight, null, Modifier.size(14.dp).rotate(angle), tint = colors.primary)
        }
        TopBarMenu(expanded, height, onDismiss = { expanded = false }) {
            val terms = remember(school, selected, today, cachedKeys) {
                school.choices(today, cachedKeys + selected.key)
            }
            Card(modifier = Modifier.width(248.dp), insideMargin = PaddingValues(4.dp)) {
                LazyColumn(
                    modifier = Modifier.heightIn(max = 280.dp),
                    state = rememberLazyListState(terms.indexOf(selected).coerceAtLeast(0)),
                ) {
                    items(terms, key = { it.key }) { term ->
                        val checked = term == selected
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                                .background(if (checked) colors.primary.copy(alpha = 0.1f) else Color.Transparent)
                                .selectable(checked, role = Role.RadioButton) {
                                    expanded = false
                                    if (!checked) onSelect(term)
                                }
                                .heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                term.fullLabel, modifier = Modifier.weight(1f),
                                style = MiuixTheme.textStyles.body2,
                                color = if (checked) colors.primary else colors.onSurface,
                            )
                            if (checked) Text("✓", color = colors.primary, modifier = Modifier.padding(start = 6.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CalendarMonths(
    state: ScheduleUiState,
    selectedWeek: Int,
    today: LocalDate,
    padding: PaddingValues,
    onSelectWeek: (Int) -> Unit,
) {
    val semester = state.semester
    val totalWeeks = state.totalWeeks
    val partial = state.includesSchool && (!state.hasSchoolData || state.rulesError != null)
    val months = remember(semester, totalWeeks) { teachingMonths(totalWeeks, semester) }
    val weekToShow = selectedWeek.coerceIn(1, totalWeeks)
    val initialMonth = YearMonth.from(semester.mondayOf(weekToShow))
    val index = months.indexOf(initialMonth).coerceAtLeast(0)
    val list = rememberLazyListState(initialFirstVisibleItemIndex = index)
    LaunchedEffect(index) {
        if (list.firstVisibleItemIndex != index) list.scrollToItem(index)
    }
    LazyColumn(
        state = list,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding() + 16.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(months, key = { it.toString() }) { month ->
            val calendar = remember(month, state.schedule, state.rules) {
                TeachingMonth(month, state.schedule, state.rules)
            }
            AppCard(
                modifier = Modifier.fillMaxWidth(),
                insideMargin = PaddingValues(horizontal = 8.dp, vertical = 12.dp),
            ) {
                MonthHeader(calendar, state.calendar, partial)
                for (week in calendar.weeks) {
                    CalendarWeekRow(month, week, weekToShow == week.number, today, partial) { onSelectWeek(week.number) }
                }
            }
        }
    }
}

@Composable
private fun MonthHeader(calendar: TeachingMonth, school: SchoolCalendar, partial: Boolean) {
    val colors = MiuixTheme.colorScheme
    val month = calendar.month
    Row(
        Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, top = 4.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = "${month.year} 年 ${month.monthValue} 月",
            style = MiuixTheme.textStyles.title4,
            color = colors.onSurface,
        )
        Text(
            text = when {
                partial -> "本地共 ${calendar.lessonCount} 次课"
                calendar.teachingDays == 0 -> "本月无课"
                else -> "${calendar.teachingDays} 天有课 · ${calendar.lessonCount} 次课"
            },
            modifier = Modifier.weight(1f),
            textAlign = TextAlign.End,
            style = MiuixTheme.textStyles.footnote2,
            color = colors.onSurfaceVariantSummary,
        )
    }
    Row(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
        for ((weekday, label) in columnLabels.withIndex()) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                Text(label, style = MiuixTheme.textStyles.footnote2, color = weekdayHeaderColor(school, weekday))
            }
        }
    }
}

@Composable
private fun CalendarWeekRow(
    month: YearMonth,
    week: CalendarWeek,
    isSelected: Boolean,
    today: LocalDate,
    partial: Boolean,
    onClick: () -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    val days = week.days
    Row(
        modifier = Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(if (isSelected) colors.primary.copy(alpha = 0.13f) else Color.Transparent)
            .clickable(role = Role.Button, onClickLabel = "查看课表", onClick = onClick)
            .clearAndSetSemantics {
                selected = isSelected
                contentDescription = buildString {
                    append("第 ${week.number} 周，")
                    append(days.first().date.format(spokenDate)).append("至").append(days.last().date.format(spokenDate))
                    if (days.any { it.date == today }) append("，本周")
                    if (days.none { it.lessons > 0 }) append(if (partial) "，本地暂无课程" else "，无课")
                    else if (partial) append("，仅含本地课程")
                    days.forEachIndexed { index, day ->
                        if (day.lessons > 0) append("，周${columnLabels[index + 1]} ${day.lessons} 次课")
                    }
                }
            }
            .heightIn(min = 48.dp).padding(vertical = 4.dp),
    ) {
        Box(Modifier.weight(1f).heightIn(min = 32.dp), contentAlignment = Alignment.Center) {
            Text(
                text = week.number.toString(),
                style = MiuixTheme.textStyles.footnote1,
                color = colors.primary,
                fontWeight = FontWeight.Bold,
            )
        }
        for (day in days) {
            val date = day.date
            val count = day.lessons
            val isToday = date == today
            val outside = date.month != month.month && !isToday
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    modifier = Modifier.sizeIn(minWidth = 32.dp, minHeight = 32.dp)
                        .background(if (isToday) colors.primary else Color.Transparent, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = date.dayOfMonth.toString(),
                        style = MiuixTheme.textStyles.body1,
                        color = when {
                            isToday -> colors.onPrimary
                            outside -> colors.onSurfaceVariantSummary.copy(alpha = 0.55f)
                            else -> colors.onSurface
                        },
                        fontWeight = if (isSelected || isToday) FontWeight.Bold else FontWeight.Normal,
                    )
                }
                if (count > 0) LessonDots(count, colors.primary.copy(alpha = if (outside) 0.4f else 1f))
            }
        }
    }
}

@Composable
private fun LessonDots(count: Int, color: Color) {
    // Use a number when the narrow calendar column cannot fit more dots.
    if (count > 5) {
        Text("${count}次", style = MiuixTheme.textStyles.footnote2, color = color)
        return
    }
    Canvas(Modifier.fillMaxWidth().height(8.dp)) {
        val step = minOf(6.5.dp.toPx(), size.width / 5)
        val radius = step * 0.31f
        val start = center.x - (count - 1) * step / 2
        repeat(count) { drawCircle(color, radius, Offset(start + it * step, center.y)) }
    }
}
