package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.foundation.layout.wrapContentWidth
import com.sh1roko.sdjupocket.ui.component.InkScrollPane
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import com.sh1roko.sdjupocket.ui.component.pageInteraction
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.sh1roko.sdjupocket.data.model.AcademicTerm
import com.sh1roko.sdjupocket.data.model.Semester
import com.sh1roko.sdjupocket.ui.component.AppCard
import com.sh1roko.sdjupocket.ui.component.InkScaffold
import com.sh1roko.sdjupocket.ui.component.TopBarAction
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
    selectedWeek: Int,
    onSelectTerm: (AcademicTerm) -> Unit,
    retry: () -> Unit,
    onBack: () -> Unit,
    onSelectWeek: (Int) -> Unit,
) {
    val today = LocalDate.now()
    val semester = state.semester
    val thisWeek = semester.weekOf(today)
    val year = state.term.startYear
    InkScaffold(
        title = "教学日历",
        onBack = onBack,
        actions = {
            TermMenu(state.term, state.cachedTermKeys, onSelectTerm)
        },
    ) { insets ->
        InkScrollPane(
            insets,
            Modifier.wrapContentWidth(Alignment.CenterHorizontally).widthIn(max = 600.dp).fillMaxWidth().padding(horizontal = 12.dp),
            header = {
                val status = when {
                    !state.loaded -> ""
                    state.refreshing -> " · 更新中"
                    state.fromCache -> " · 离线"
                    else -> ""
                }
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "$year–${year + 1} 学年" +
                            if (state.loaded) " · 共 ${state.totalWeeks} 周$status" else "",
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        modifier = Modifier.weight(1f).padding(start = 8.dp),
                    )
                    if (state.loaded && thisWeek in 1..state.totalWeeks) {
                        TopBarAction("回到本周") { onSelectWeek(thisWeek) }
                    }
                }
            },
        ) { padding ->
            AnimatedContent(
                targetState = state,
                contentKey = { it.term to it.loaded },
                transitionSpec = { fadeIn(tween(180, 55)) togetherWith fadeOut(tween(115)) },
                label = "calendar term",
            ) { shown ->
                Box(Modifier.fillMaxSize().pageInteraction(shown.term == state.term && shown.loaded == state.loaded)) {
                    if (shown.loaded) {
                        CalendarMonths(shown.semester, shown.totalWeeks, selectedWeek, today, padding, onSelectWeek)
                    } else {
                        AppCard(Modifier.fillMaxWidth().padding(padding), insideMargin = PaddingValues(16.dp)) {
                            Text(shown.error ?: "正在读取${shown.term.label}课表…")
                            if (shown.error != null) TopBarAction("重试", onClick = retry)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TermMenu(selected: AcademicTerm, cachedKeys: List<String>, onSelect: (AcademicTerm) -> Unit) {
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
        if (expanded) {
            val terms = remember(selected, cachedKeys) {
                AcademicTerm.choices(AcademicTerm.current(), cachedKeys + selected.key)
            }
            Popup(
                alignment = Alignment.TopEnd,
                offset = IntOffset(0, height),
                onDismissRequest = { expanded = false },
                properties = PopupProperties(focusable = true),
            ) {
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
}

@Composable
private fun CalendarMonths(
    semester: Semester,
    totalWeeks: Int,
    selectedWeek: Int,
    today: LocalDate,
    padding: PaddingValues,
    onSelectWeek: (Int) -> Unit,
) {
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
            val weeks = remember(month, totalWeeks, semester) { month.teachingWeeks(totalWeeks, semester) }
            AppCard(
                modifier = Modifier.fillMaxWidth(),
                insideMargin = PaddingValues(horizontal = 8.dp, vertical = 12.dp),
            ) {
                MonthHeader(month)
                for (week in weeks) {
                    CalendarWeekRow(semester, month, week, weekToShow == week, today) { onSelectWeek(week) }
                }
            }
        }
    }
}

@Composable
private fun MonthHeader(month: YearMonth) {
    val colors = MiuixTheme.colorScheme
    Text(
        text = "${month.year} 年 ${month.monthValue} 月",
        style = MiuixTheme.textStyles.title4,
        color = colors.onSurface,
        modifier = Modifier.padding(start = 10.dp, top = 4.dp, bottom = 12.dp),
    )
    Row(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
        for (label in columnLabels) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                Text(label, style = MiuixTheme.textStyles.footnote2, color = colors.onSurfaceVariantSummary)
            }
        }
    }
}

@Composable
private fun CalendarWeekRow(
    semester: Semester,
    month: YearMonth,
    week: Int,
    isSelected: Boolean,
    today: LocalDate,
    onClick: () -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    val dates = remember(semester, week) { semester.datesOf(week) }
    val isThisWeek = today in dates
    Row(
        modifier = Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(if (isSelected) colors.primary.copy(alpha = 0.13f) else Color.Transparent)
            .clickable(role = Role.Button, onClickLabel = "查看课表", onClick = onClick)
            .clearAndSetSemantics {
                selected = isSelected
                contentDescription = "第 $week 周，${dates.first().format(spokenDate)}至${dates.last().format(spokenDate)}" +
                    if (isThisWeek) "，本周" else ""
            }
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            Text(
                text = week.toString(),
                style = MiuixTheme.textStyles.footnote1,
                color = colors.primary,
                fontWeight = FontWeight.Bold,
            )
        }
        for (date in dates) {
            val isToday = date == today
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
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
                            date.month != month.month -> colors.onSurfaceVariantSummary.copy(alpha = 0.55f)
                            else -> colors.onSurface
                        },
                        fontWeight = if (isSelected || isToday) FontWeight.Bold else FontWeight.Normal,
                    )
                }
            }
        }
    }
}
