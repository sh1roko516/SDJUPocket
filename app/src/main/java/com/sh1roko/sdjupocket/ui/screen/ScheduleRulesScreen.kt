package com.sh1roko.sdjupocket.ui.screen

import com.sh1roko.sdjupocket.ui.component.SettingsReveal
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sh1roko.sdjupocket.data.model.*
import com.sh1roko.sdjupocket.ui.component.*
import com.sh1roko.sdjupocket.ui.viewmodel.ScheduleUiState
import com.sh1roko.sdjupocket.ui.viewmodel.ScheduleViewModel
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal val ruleDays = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")

internal fun weekText(weeks: Set<Int>): String {
    if (weeks.isEmpty()) return "未选择周次"
    val sorted = weeks.sorted()
    val groups = mutableListOf<String>()
    var first = sorted.first()
    var last = first
    fun append() { groups += if (first == last) "$first" else "$first–$last" }
    for (week in sorted.drop(1)) {
        if (week != last + 1) {
            append()
            first = week
        }
        last = week
    }
    append()
    return "第" + groups.joinToString("、") + "周"
}

internal fun slotText(slot: Int, span: Int): String =
    if (span == 1) "第${slot}节" else "第$slot–${slot + span - 1}节"

internal fun ScheduleRule.rangeText(): String = when {
    wholeCourse -> "本学期全部同名课程"
    else -> "${weekText(weeks)} · ${ruleDays[weekday - 1]} · ${slotText(slot, span)}"
}

private val ScheduleRule.label: String get() = when (kind) {
    RuleKind.Add -> "自定义 · $name"
    RuleKind.Hide -> "隐藏 · $target"
    RuleKind.Edit -> "修改 · $target"
}

private class Confirmation(val title: String, val description: String, val accept: () -> Unit)

@Composable
internal fun ScheduleRulesScreen(
    cellKey: String?,
    active: Boolean,
    onBack: () -> Unit,
    model: ScheduleViewModel = viewModel(),
) {
    val state by model.uiState.collectAsState()
    if (!state.loaded || !state.rulesReady) {
        SubPageScaffold("课表规则", onBack) {
            if (state.rulesError != null) {
                Text(state.rulesError.orEmpty())
                TopBarAction("重试") { model.load() }
            } else if (state.refreshing || !state.rulesReady) QueryPlaceholder("正在读取课表…", Modifier.padding(16.dp))
            else Text("请先在教学日历中选择可用学期")
        }
        return
    }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val stillActive by rememberUpdatedState(active)
    val date = remember(cellKey) { cellKey?.substringBefore('/')?.let(LocalDate::parse) }
    val slot = cellKey?.substringAfter('/')?.substringBefore('/')?.toInt() ?: 1
    val quickAdd = cellKey?.endsWith("/add") == true
    val week = date?.let(state.semester::weekOf) ?: model.visibleWeek.coerceIn(1, state.totalWeeks)
    if (week !in 1..state.totalWeeks) {
        SubPageScaffold("课表规则", onBack) { RuleHint("所选日期已不在本学期课表中") }
        return
    }
    var busy by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<Confirmation?>(null) }
    var editorTarget by rememberSaveable { mutableStateOf<ByteArray?>(null) }
    var editing by rememberSaveable { mutableStateOf(false) }
    val initial = rememberSaveable {
        ScheduleRule(kind = RuleKind.Add, term = state.semester.firstMonday.toString(), weekday = date?.dayOfWeek?.value ?: 1, slot = slot,
            weeks = setOf(week), name = "新课程").let(ScheduleRuleCodec::encode)
    }

    fun open(rule: ScheduleRule) {
        if (busy || !active) return
        if (rule.target.length > 512) {
            Toast.makeText(context, "教务课程名过长，无法设置规则", Toast.LENGTH_SHORT).show()
            return
        }
        editorTarget = ScheduleRuleCodec.encode(rule)
        editing = true
    }

    fun commit(rule: ScheduleRule, remove: Boolean = false, close: Boolean = true) {
        if (busy || !active) return
        busy = true
        scope.launch {
            try {
                model.saveRule(rule, remove)
                if (close && stillActive) {
                    if (date != null) onBack() else editing = false
                }
                val message = when {
                    remove -> "规则已删除"
                    rule.enabled && rule.kind == RuleKind.Hide -> "已隐藏，可在「规则」中恢复"
                    else -> "规则已保存"
                }
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                Toast.makeText(context, "规则保存失败，请检查账号和存储空间", Toast.LENGTH_SHORT).show()
            } finally {
                busy = false
            }
        }
    }

    fun hide(rule: ScheduleRule) {
        confirm = Confirmation("隐藏课程？", "《${rule.target}》\n${rule.rangeText()}\n可在课表右上角「规则」中恢复。") {
            commit(rule)
        }
    }

    fun remove(rule: ScheduleRule) {
        confirm = Confirmation("删除规则？", "${rule.label}\n${rule.rangeText()}\n只删除本地规则，教务课表不受影响。") {
            commit(rule, remove = true)
        }
    }

    AnimatedDetailPage(
        target = editing, isDetail = { it }, label = "schedule rule editor",
        previousPage = { false }, active = active, onBack = { editing = false },
    ) { nested ->
        val bytes = if (quickAdd) initial else editorTarget
        if ((nested || quickAdd) && bytes != null) {
            val rule = remember(bytes) { ScheduleRuleCodec.decode(bytes) }
            key(rule.id) {
                ScheduleRuleEditor(
                    rule, state, week, busy,
                    onBack = { if (quickAdd) onBack() else editing = false },
                    onSave = { commit(it) },
                    onRemove = { remove(rule) },
                )
            }
        } else if (date == null) {
            RuleList(state, busy, onBack, onAdd = {
                open(ScheduleRule(kind = RuleKind.Add, term = state.semester.firstMonday.toString(), name = "新课程", weekday = 1, slot = 1, weeks = setOf(week)))
            }, onEdit = ::open, onToggle = { commit(it, close = false) })
        } else {
            CourseDetails(state, date, slot, onBack, ::open, ::hide) { rule ->
                val single = rule.weeks.size == 1
                confirm = Confirmation(
                    if (single) "停用这门课？" else "取消本周课程？",
                    if (single) "只有本周安排了这门课，可在规则中重新启用。" else "仅从第${week}周移除《${rule.name}》，其他周保持不变。",
                ) {
                    commit(if (single) rule.copy(enabled = false) else rule.copy(weeks = rule.weeks - week))
                }
            }
        }
    }
    confirm?.let { action ->
        ActionDialog(action.title, action.description, "确定", onDismiss = { confirm = null }, enabled = !busy) {
            confirm = null
            action.accept()
        }
    }
}

@Composable
private fun RuleList(
    state: ScheduleUiState, busy: Boolean, onBack: () -> Unit,
    onAdd: () -> Unit, onEdit: (ScheduleRule) -> Unit, onToggle: (ScheduleRule) -> Unit,
) {
    var picking by rememberSaveable { mutableStateOf(false) }
    val rules = state.rules.items
    SubPageScaffold("课表规则", onBack) {
        SettingsSection("${state.term.label} · 添加规则") {
            SettingNavRow("添加自定义课程", "也可以点击课表空格，自动带入时间", onClick = onAdd)
            SettingsRowDivider()
            SettingNavRow("按课程设置", if (picking) "收起课程列表" else "隐藏或修改本学期的同名课程") { picking = !picking }
        }
        SettingsReveal(picking) {
            val names = remember(state.schedule) { state.schedule.courseNames() }
            SettingsSection("选择教务课程") {
                if (names.isEmpty()) SettingsRow("暂无教务课程", subtitle = "请先刷新课表")
                names.forEachIndexed { i, name ->
                    if (i != 0) SettingsRowDivider()
                    SettingsRow(name, trailing = {
                        Row {
                            for (kind in listOf(RuleKind.Hide, RuleKind.Edit)) {
                                TopBarAction(if (kind == RuleKind.Hide) "隐藏" else "修改") {
                                    val rule = ScheduleRule(kind, term = state.semester.firstMonday.toString(), target = name)
                                    onEdit(rules.find { it.id == rule.id } ?: rule)
                                }
                            }
                        }
                    })
                }
            }
        }
        SettingsSection("本学期 · 已启用 ${rules.count { it.enabled }} / ${rules.size}") {
            if (rules.isEmpty()) SettingsRow("暂无规则", subtitle = "规则只影响本机课表和今日课表，刷新教务数据后仍然有效。")
            rules.forEachIndexed { i, rule ->
                key(rule.id) {
                    if (i != 0) SettingsRowDivider()
                    SettingsRow(rule.label, subtitle = rule.rangeText(), onClick = { onEdit(rule) }, trailing = {
                        top.yukonga.miuix.kmp.basic.Switch(
                            checked = rule.enabled, enabled = !busy,
                            onCheckedChange = { onToggle(rule.copy(enabled = it)) },
                        )
                    })
                }
            }
        }
        RuleHint("点规则可编辑或删除。隐藏优先于修改，单次修改优先于整门课修改。规则随同账号的加密备份迁移。")
    }
}

@Composable
internal fun RuleHint(text: String) {
    Text(text, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        modifier = Modifier.padding(horizontal = 28.dp, vertical = 10.dp))
}

@Composable
private fun CourseDetails(
    state: ScheduleUiState, date: LocalDate, slot: Int, onBack: () -> Unit,
    onEdit: (ScheduleRule) -> Unit, onHide: (ScheduleRule) -> Unit, onSkip: (ScheduleRule) -> Unit,
) {
    val week = state.semester.weekOf(date)
    val entries = remember(state.schedule, state.rules, date, slot) {
        state.schedule.weekDays(week, state.rules)[date.dayOfWeek.value - 1].cells
            .firstOrNull { slot in it.slot until it.slot + it.span }?.entries.orEmpty()
    }
    SubPageScaffold("课程详情", onBack) {
        if (entries.isEmpty()) {
            if (state.refreshing) QueryPlaceholder("正在读取课表…", Modifier.padding(16.dp))
            else RuleHint("这节课已不在当前课表中")
        }
        if (entries.size > 1) RuleHint("这个时段有 ${entries.size} 门课程重叠，已全部列出。")
        for (entry in entries) {
            val custom = entry.customId?.let { id -> state.rules.items.find { it.customId == id } }
            val weeks = remember(state.schedule, entry, custom) {
                custom?.weeks ?: state.schedule.weeksOf(entry.originalName, date.dayOfWeek.value, entry.slot)
            }
            SettingsSection(if (custom == null) "教务课程" else "自定义课程") {
                SettingsRow(entry.name, subtitle = "$date  ${ruleDays[date.dayOfWeek.value - 1]} · 第${week}周")
                SettingsRowDivider()
                SettingsRow("上课时间", subtitle = "${slotText(entry.slot, entry.span)}   ${entry.startTime} – ${entry.endTime}")
                SettingsRow("上课地点", subtitle = entry.place.ifBlank { "未填写" })
                SettingsRow(if (custom == null) "教务安排 · 同一时段" else "上课周次", subtitle = weekText(weeks))
                if (entry.originalName != entry.name) SettingsRow("教务名称", subtitle = entry.originalName)
                if (entry.teacher.isNotBlank()) SettingsRow("教师", subtitle = entry.teacher)
                if (entry.note.isNotBlank()) SettingsRow("备注", subtitle = entry.note)
            }
            SettingsSection("快捷操作") {
                if (custom != null) {
                    SettingNavRow("编辑自定义课程", "修改信息、时间或周次") { onEdit(custom) }
                    SettingsRowDivider()
                    SettingActionRow("本周不显示", { onSkip(custom) })
                } else {
                    for (whole in listOf(false, true)) {
                        val edit = ScheduleRule.forCourse(entry, RuleKind.Edit, whole)
                        if (whole) SettingsRowDivider()
                        SettingNavRow(if (whole) "编辑整门课程" else "编辑本次课程", edit.rangeText()) {
                            onEdit(state.rules.items.find { it.id == edit.id } ?: edit)
                        }
                    }
                    SettingsRowDivider()
                    SettingActionRow("仅隐藏这一次", { onHide(ScheduleRule.forCourse(entry, RuleKind.Hide, false)) })
                    SettingsRowDivider()
                    SettingActionRow("隐藏整门课程", { onHide(ScheduleRule.forCourse(entry, RuleKind.Hide, true)) })
                }
            }
        }
    }
}
