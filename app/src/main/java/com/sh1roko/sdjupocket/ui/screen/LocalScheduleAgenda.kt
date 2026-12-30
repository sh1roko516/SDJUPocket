package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.sh1roko.sdjupocket.data.model.RuleKind
import com.sh1roko.sdjupocket.data.model.ScheduleRule
import com.sh1roko.sdjupocket.data.model.Semester
import com.sh1roko.sdjupocket.features.schedule.IcsPreview
import com.sh1roko.sdjupocket.localmode.LocalSchedule
import com.sh1roko.sdjupocket.ui.component.*
import java.time.LocalDate
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun LocalScheduleAgenda(
    schedule: LocalSchedule, term: Semester, week: Int, today: LocalDate, busy: Boolean, back: () -> Unit,
    select: (Int) -> Unit, settings: () -> Unit, showAll: () -> Unit, importCalendar: () -> Unit,
    clear: () -> Unit, edit: (ScheduleRule) -> Unit,
    importTable: () -> Unit, showTable: (Boolean) -> Unit, removeTable: () -> Unit,
) {
    val monday = term.mondayOf(week)
    var pickingWeek by remember { mutableStateOf(false) }
    if (pickingWeek) WorkspaceDialog("选择教学周", { pickingWeek = false }) {
        for (number in 1..term.teachingWeeks) {
            val date = term.mondayOf(number)
            SettingChoiceRow(
                "第 $number 周" + if (number == term.weekOf(today)) " · 本周" else "", week == number,
                { select(number); pickingWeek = false }, "$date 至 ${date.plusDays(6)}",
            )
        }
    }
    val entries = remember(schedule, week) { term.datesOf(week).associateWith(schedule::entries) }
    val manual = remember(schedule) { schedule.courses.associateBy { it.customId } }
    InkScaffold("本地课表", back, actions = {
        TopBarAction("添加", enabled = !busy) {
            edit(ScheduleRule(
                RuleKind.Add, weekday = if (term.weekOf(today) == week) today.dayOfWeek.value else 1,
                slot = 1, weeks = setOf(week), term = term.firstMonday.toString(),
            ))
        }
    }) { insets ->
        key(week) {
            LazyColumn(contentPadding = insets, modifier = Modifier.pageWidth()) {
                item {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        TopBarAction("上周", enabled = week > 1 && !busy) { select(week - 1) }
                        TopBarAction("第 $week 周 ▾", enabled = !busy) { pickingWeek = true }
                        TopBarAction("下周", enabled = week < term.teachingWeeks && !busy) { select(week + 1) }
                    }
                    RuleHint("$monday 至 ${monday.plusDays(6)}" + if (term.weekOf(today) == week) " · 本周" else "")
                    if (busy) LoadingHint("正在处理课表", Modifier.padding(horizontal = 16.dp))
                    if (entries.values.all { it.isEmpty() }) {
                        RuleHint("本周还没有课程。点右上角「添加」安排课程，也可以导入日历或表格。")
                    }
                }
                for ((date, lessons) in entries) if (lessons.isNotEmpty()) {
                    item {
                        Text(
                            "${ruleDays[date.dayOfWeek.value - 1]}  ${date.monthValue}/${date.dayOfMonth}" +
                                if (date == today) " · 今天" else "",
                            Modifier.padding(start = 20.dp, top = 14.dp),
                            color = if (date == today) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onBackground,
                            style = MiuixTheme.textStyles.footnote1,
                        )
                    }
                    items(lessons) { entry ->
                        val detail = listOf(entry.place, entry.teacher, entry.note).filter { it.isNotBlank() }
                        val rule = entry.customId?.let(manual::get)
                        val source = remember(schedule, entry) { schedule.fileSource(entry) }
                        LocalLessonRow(
                            entry.name,
                            (listOfNotNull("${entry.startTime} – ${entry.endTime}", source) + detail)
                                .joinToString(" · "),
                            if (rule == null || busy) null else ({ edit(rule) }),
                        )
                    }
                }
                item {
                    SettingsSection("课表管理", Modifier.padding(bottom = 24.dp)) {
                        SettingNavRow("调整学期", "${term.firstMonday} 起 · 共 ${term.teachingWeeks} 周") {
                            if (!busy) settings()
                        }
                        if (manual.isNotEmpty()) {
                            SettingsRowDivider()
                            SettingNavRow("全部手动课程", "含其他周和已停用的课程", manual.size.toString()) {
                                if (!busy) showAll()
                            }
                        }
                        SettingsRowDivider()
                        SettingNavRow("导入 ICS 日历", "按设备时区读取本学期课程，限 1 MiB 以内的 UTF-8 文件") {
                            if (!busy) importCalendar()
                        }
                        if (schedule.imported.isNotEmpty() && !busy) {
                            SettingsRowDivider()
                            SettingActionRow(
                                "移除 ICS 日历",
                                confirmAction("移除日历课程？", "将移除日历的 ${schedule.imported.size} 次课，其他来源不受影响。", "移除", clear),
                                danger = true,
                            )
                        }
                        SettingsRowDivider()
                        if (schedule.table.isEmpty()) {
                            SettingNavRow("导入 CSV 表格", "按日期导入本学期课程，可单独隐藏或移除") {
                                if (!busy) importTable()
                            }
                        } else {
                            SettingSwitchRow(
                                "显示表格课表", schedule.tableEnabled, showTable,
                                subtitle = "共 ${schedule.table.size} 次课，关闭后仍保留记录", enabled = !busy,
                            )
                            if (!busy) {
                                SettingsRowDivider()
                                SettingActionRow(
                                    "移除表格课表",
                                    confirmAction("移除表格课表？", "将删除导入的 ${schedule.table.size} 次课，其他来源不受影响。", "移除", removeTable),
                                    danger = true,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun LocalLessonRow(title: String, subtitle: String, onClick: (() -> Unit)? = null) {
    AppCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), insideMargin = PaddingValues(0.dp)) {
        if (onClick != null) SettingNavRow(title, subtitle, onClick = onClick)
        else SettingsRow(title, subtitle = subtitle)
    }
}

@Composable
internal fun LocalCalendarPreview(preview: IcsPreview, existing: Int, busy: Boolean, back: () -> Unit, apply: () -> Unit) {
    var confirming by remember { mutableStateOf(false) }
    InkScaffold("日历预览", back, actions = {
        TopBarAction("导入", busy = busy) { if (existing == 0) apply() else confirming = true }
    }) { insets ->
        LazyColumn(contentPadding = insets, modifier = Modifier.pageWidth()) {
            item {
                RuleHint("导入 ${preview.lessons.size} 次课 · 跳过 ${preview.skipped} 个日程 · 去重 ${preview.duplicates} 次课")
                RuleHint("仅导入本学期的定时课程，与手动课程并列显示。")
            }
            items(preview.lessons) {
                LocalLessonRow(it.name, "${it.date} · ${it.start} – ${it.end}  ${it.place}")
            }
        }
    }
    if (confirming) ActionDialog(
        "替换日历课程？", "将替换原有的 $existing 次日历课程，其他来源不受影响。", "替换",
        onDismiss = { confirming = false }, enabled = !busy,
    ) { confirming = false; apply() }
}
