package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.sh1roko.sdjupocket.contracts.academic.Credits
import com.sh1roko.sdjupocket.contracts.academic.Exam
import com.sh1roko.sdjupocket.contracts.academic.ExamGroup
import com.sh1roko.sdjupocket.contracts.academic.TrainingPlan
import com.sh1roko.sdjupocket.contracts.study.StudyAssignment
import com.sh1roko.sdjupocket.data.local.OverviewItem
import com.sh1roko.sdjupocket.data.local.OverviewOption
import com.sh1roko.sdjupocket.data.local.OverviewOptions
import com.sh1roko.sdjupocket.data.model.ScheduleEntry
import com.sh1roko.sdjupocket.extensions.PluginNode
import com.sh1roko.sdjupocket.ui.viewmodel.CardSummaryState
import com.sh1roko.sdjupocket.ui.viewmodel.CourseDay
import com.sh1roko.sdjupocket.data.model.Semester
import com.sh1roko.sdjupocket.di.ServiceLocator
import com.sh1roko.sdjupocket.ui.component.SettingSwitchRow
import com.sh1roko.sdjupocket.ui.component.SettingsReveal
import com.sh1roko.sdjupocket.ui.component.TopBarAction
import com.sh1roko.sdjupocket.ui.component.resultEntrance
import com.sh1roko.sdjupocket.ui.viewmodel.AcademicState
import com.sh1roko.sdjupocket.ui.viewmodel.ElectricitySummaryState
import com.sh1roko.sdjupocket.ui.viewmodel.StudyUiState
import java.time.LocalDate
import java.time.LocalTime
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun OverviewOptionsDialog(
    card: OverviewItem,
    options: OverviewOptions,
    tomorrow: Boolean = false,
    presentation: PluginNode? = null,
    dismiss: () -> Unit,
    save: (OverviewOptions) -> Unit,
) {
    var encoded by rememberSaveable(card) { mutableStateOf(options.encode()) }
    val draft = remember(encoded) { OverviewOptions.decode(encoded) }
    val defaults = draft.reset(card)
    val colors = MiuixTheme.colorScheme
    Dialog(onDismissRequest = dismiss) {
        Card(Modifier.fillMaxWidth().resultEntrance(), insideMargin = PaddingValues(vertical = 8.dp, horizontal = 4.dp)) {
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text((if (tomorrow) "明日课表" else card.title) + "设置", Modifier.weight(1f), style = MiuixTheme.textStyles.title3)
                TopBarAction("恢复默认", enabled = defaults != draft) { encoded = defaults.encode() }
            }
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                Text("效果预览 · 示例数据", Modifier.padding(horizontal = 16.dp),
                    style = MiuixTheme.textStyles.footnote2, color = colors.onSurfaceVariantSummary)
                AnimatedContent(
                    targetState = draft,
                    transitionSpec = { fadeIn(tween(160, 65)) togetherWith fadeOut(tween(95)) },
                    label = "card preview",
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)
                        .background(colors.primary.copy(alpha = 0.07f), RoundedCornerShape(16.dp))
                        .padding(14.dp),
                ) { preview ->
                    OverviewPreview(card, preview, tomorrow, presentation)
                }
                OverviewOption.entries.filter { it.card == card && !(tomorrow && it == OverviewOption.Remaining) }.forEach { option ->
                    val visible = when (option) {
                        OverviewOption.EndTime, OverviewOption.Teacher, OverviewOption.Remaining,
                        OverviewOption.LessonNote, OverviewOption.FullPlace -> draft[OverviewOption.Courses]
                        OverviewOption.Year -> draft[OverviewOption.Date]
                        OverviewOption.BalanceDate -> draft[OverviewOption.Balance]
                        OverviewOption.HandMotion, OverviewOption.DialLeft -> draft[OverviewOption.Dial]
                        else -> true
                    }
                    SettingsReveal(visible) {
                        val available = draft.isAvailable(option)
                        val alpha by animateFloatAsState(if (available) 1f else 0.48f, tween(165), label = "option availability")
                        Box(Modifier.alpha(alpha)) {
                            SettingSwitchRow(
                                title = option.title,
                                checked = draft[option],
                                enabled = available,
                                onCheckedChange = { encoded = draft.set(option, it).encode() },
                                subtitle = when (option) {
                                    OverviewOption.ChineseClock -> "用汉字显示时段和时分，自动停用秒钟和 24 小时制"
                                    OverviewOption.Week -> "仅在教学周内显示"
                                    OverviewOption.Courses -> "关闭后只显示课程摘要"
                                    OverviewOption.Deadline -> "关闭后仍显示剩余时间"
                                    OverviewOption.ParcelCount -> "关闭后仅保留入口，概览不再发起包裹查询"
                                    OverviewOption.ExamSeat -> "仅在教务系统已公布时显示"
                                    OverviewOption.CreditGap -> "按要求学分减去已通过学分计算，各类别要求以培养方案为准"
                                    OverviewOption.LessonNote -> "仅显示课表规则中填写的备注"
                                    else -> null
                                },
                            )
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(end = 4.dp), horizontalArrangement = Arrangement.End) {
                TopBarAction("取消", onClick = dismiss)
                TopBarAction("保存", enabled = draft != options) { save(draft) }
            }
        }
    }
}

// Fixed lesson time makes the finished-course switch visible even in the evening.
@Composable
internal fun OverviewPreview(
    card: OverviewItem, options: OverviewOptions, tomorrow: Boolean = false, presentation: PluginNode? = null,
) {
    CompositionLocalProvider(LocalOverviewPreview provides true) {
        PreviewContent(card, options, tomorrow, presentation)
    }
}

@Composable
private fun PreviewContent(card: OverviewItem, options: OverviewOptions, tomorrow: Boolean, presentation: PluginNode?) {
    val school = ServiceLocator.schoolCalendar
    val date = remember(school) { LocalDate.now(school.zone) }
    val weeks = remember(school, date) { school.suggested(school.current(date)).teachingWeeks }
    val demoWeek = minOf(5, weeks)
    val now = remember(school, date) {
        val first = school.slots.first()
        val sample = school.slots.getOrNull(1)?.let {
            maxOf(date.atTime(LocalTime.parse(first.second)), date.atTime(LocalTime.parse(it.first)).minusMinutes(10))
        } ?: date.atTime(LocalTime.parse(first.first))
        mutableStateOf(sample.atZone(school.zone).toInstant())
    }
    val power = remember(date) {
        ElectricitySummaryState(
            roomNo = "示例宿舍", electricityAvailable = true, remainingKwh = 86.54, estimatedDays = 14.7,
            yesterdayUsage = 4.26, powerDate = date.toString(),
        )
    }
    val balance = remember(date) {
        CardSummaryState(
            cardAvailable = true, cardBalance = 56.8, balanceDate = date.toString(),
            todaySpend = 12.5, weekSpend = 63.2, monthSpend = 246.3,
        )
    }
    when (card) {
        OverviewItem.Clock -> ClockFace(true, options, Semester(Semester.startOf(date, demoWeek), weeks), school.zone)
        OverviewItem.Schedule -> {
            val preview = remember(school, date, tomorrow) {
                val day = (if (tomorrow) date.plusDays(1) else date).toString()
                CourseDay(entries = buildList {
                    val (start, end) = school.slots.first()
                    add(ScheduleEntry(day, "程序设计", "实验楼 A201", start, end, demoWeek, 1, teacher = "李老师"))
                    school.slots.getOrNull(1)?.let { (next, finish) ->
                        add(ScheduleEntry(day, "高等数学", "教学楼 C203", next, finish, demoWeek, 2, teacher = "陈老师", note = "带上习题册"))
                    }
                })
            }
            TodayScheduleCard(preview, now, options, null, tomorrow, school.zone)
        }
        OverviewItem.Card -> CampusCardSummary(Modifier, balance, options, null)
        OverviewItem.Electricity -> ElectricitySummary(Modifier, power, options, null)
        OverviewItem.Station -> StationSummary(options, "2 件待取", "查看身份码与包裹详情", null)
        OverviewItem.Homework -> {
            val state = remember(now) {
                val assignments = listOf("函数与极限" to "高等数学", "实验报告" to "大学物理", "阅读练习" to "大学英语")
                    .mapIndexed { i, (title, course) ->
                        StudyAssignment(title, course, null, now.value.plusSeconds(3600L * (6 + 24 * i)), false)
                    }
                StudyUiState(connected = true, assignments = assignments)
            }
            HomeworkSummary(state, now, options, null)
        }
        OverviewItem.Exams -> {
            val state = remember(date) {
                val exams = listOf("高等数学", "大学英语", "机械制图").mapIndexed { i, subject ->
                    Exam(subject, "期末考试", "${date.plusDays(i + 1L)} 09:00–11:00", "教学楼 A20$i", mapOf("座位号" to "1$i"))
                }
                AcademicState(listOf(ExamGroup(false, exams, emptyList())))
            }
            ExamSummary(state, now, options, null, school.zone, presentation as? PluginNode.ExamSummary)
        }
        OverviewItem.Plan -> {
            val state = remember {
                AcademicState(TrainingPlan("机械设计制造及其自动化", Credits("160", "96", "44", "20", emptyMap()), emptyList()))
            }
            PlanSummaryCard(state, options, null)
        }
    }
}
