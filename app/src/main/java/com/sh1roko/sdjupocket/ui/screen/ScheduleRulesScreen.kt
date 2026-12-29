package com.sh1roko.sdjupocket.ui.screen

import com.sh1roko.sdjupocket.ui.component.SettingsReveal
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sh1roko.sdjupocket.data.local.RuleConflict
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
    LaunchedEffect(model, active) { if (active) model.openSelected() }
    // Capture a specific schedule for the editor and its asynchronous save, even after a refresh.
    val state = model.uiState.collectAsState().value
    val slots = state.calendar.slots
    // MainScreen scopes this page by school. A calendar update can also change the slots
    // of a restored editor within that same school, even with the same term and revision.
    val binding = "$slots/${state.term.key}/${state.origin.name}/${state.semester.firstMonday}/${state.sourceRevision}"
    var editingScope by rememberSaveable(cellKey) { mutableStateOf<String?>(null) }
    var editorTarget by rememberSaveable { mutableStateOf<ByteArray?>(null) }
    var editingExisting by rememberSaveable { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val stillActive by rememberUpdatedState(active)
    if (active && cellKey != null && state.loaded && editingScope == null) SideEffect { editingScope = binding }
    // A restore can publish the timetable before its rules. Keep the loaded subtree's
    // saveable state across that gap, including a retry, but never render stale actions.
    val readyState = rememberSaveableStateHolder()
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
    if (active && !busy && editingScope != null && editingScope != binding) {
        SubPageScaffold("课表规则", onBack) { RuleHint("学期或课表已变更，请返回课表重新打开。") }
        return
    }
    val context = LocalContext.current
    val date = remember(cellKey) {
        cellKey?.let { runCatching { LocalDate.parse(it.substringBefore('/')) }.getOrNull() }
    }
    val slot = if (cellKey == null) 1 else cellKey.substringAfter('/').substringBefore('/').toIntOrNull() ?: 0
    val quickAdd = cellKey?.endsWith("/add") == true
    val week = date?.let(state.semester::weekOf) ?: model.visibleWeek.coerceIn(1, state.totalWeeks)
    if ((cellKey != null && date == null) || week !in 1..state.totalWeeks || slot !in 1..slots.size) {
        SubPageScaffold("课表规则", onBack) { RuleHint("所选日期或节次已不在本学期课表中") }
        return
    }
    var confirm by remember(binding, active) { mutableStateOf<Confirmation?>(null) }

    fun original(rule: ScheduleRule) = state.rules.items.find { it.id == rule.id }

    fun open(rule: ScheduleRule) {
        if (busy || !active) return
        if (rule.target.length > 512) {
            Toast.makeText(context, "课程名过长，无法设置规则", Toast.LENGTH_SHORT).show()
            return
        }
        editingScope = binding
        val saved = original(rule)
        editorTarget = ScheduleRuleCodec.encode(saved ?: rule, slots.size)
        editingExisting = saved != null
        editing = true
    }

    fun closeEditor() {
        editing = false
        if (cellKey == null) editingScope = null
    }

    fun commit(rule: ScheduleRule, expected: ScheduleRule?, remove: Boolean = false, close: Boolean = true) {
        if (busy || !active) return
        busy = true
        scope.launch {
            try {
                model.saveRule(rule, expected, remove, state)
                if (close && stillActive) {
                    if (date != null) onBack() else closeEditor()
                }
                val message = when {
                    remove -> "规则已删除"
                    rule.enabled && rule.kind == RuleKind.Hide -> "已隐藏，可在「规则」中恢复"
                    else -> "规则已保存"
                }
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (conflict: RuleConflict) {
                Toast.makeText(context, conflict.message, Toast.LENGTH_SHORT).show()
            } catch (_: Exception) {
                Toast.makeText(context, "规则保存失败，请检查账号和存储空间", Toast.LENGTH_SHORT).show()
            } finally {
                busy = false
            }
        }
    }

    fun hide(rule: ScheduleRule) {
        val expected = original(rule)
        confirm = Confirmation("隐藏课程？", "《${rule.target}》\n${rule.rangeText()}\n可在课表右上角「规则」中恢复。") {
            commit(rule, expected)
        }
    }

    fun remove(rule: ScheduleRule) {
        confirm = Confirmation("删除规则？", "${rule.label}\n${rule.rangeText()}\n仅删除当前课表的这条规则。") {
            commit(rule, rule, remove = true)
        }
    }

    readyState.SaveableStateProvider("rules") {
        val initial = rememberSaveable {
            ScheduleRule(kind = RuleKind.Add, term = state.semester.firstMonday.toString(), weekday = date?.dayOfWeek?.value ?: 1, slot = slot,
                weeks = setOf(week), name = "新课程").let { ScheduleRuleCodec.encode(it, slots.size) }
        }

        AnimatedDetailPage(
            target = editing, isDetail = { it }, label = "schedule rule editor",
            previousPage = { false }, active = active, onBack = ::closeEditor,
        ) { nested ->
            val bytes = if (quickAdd) initial else editorTarget
            if ((nested || quickAdd) && bytes != null) {
                val rule = remember(bytes, slots) {
                    runCatching { ScheduleRuleCodec.decode(bytes, slots.size) }.getOrNull()
                }
                if (rule == null) {
                    SubPageScaffold("课表规则", onBack) { RuleHint("课程规则已失效，请返回课表重新打开。") }
                    return@AnimatedDetailPage
                }
                val expected = rule.takeIf { editingExisting && !quickAdd }
                key(rule.id) {
                    ScheduleRuleEditor(
                        rule, state, week, busy, expected,
                        onBack = { if (quickAdd) onBack() else closeEditor() },
                        onSave = { commit(it, expected) },
                        onRemove = { remove(rule) },
                    )
                }
            } else if (date == null) {
                RuleList(state, busy, onBack, onAdd = {
                    open(ScheduleRule(kind = RuleKind.Add, term = state.semester.firstMonday.toString(), name = "新课程", weekday = 1, slot = 1, weeks = setOf(week)))
                }, onEdit = ::open, onToggle = { commit(it, original(it), close = false) })
            } else {
                CourseDetails(state, date, slot, onBack, ::open, ::hide) { rule ->
                    val single = rule.weeks.size == 1
                    confirm = Confirmation(
                        if (single) "停用这门课？" else "取消本周课程？",
                        if (single) "只有本周安排了这门课，可在规则中重新启用。" else "仅从第${week}周移除《${rule.name}》，其他周保持不变。",
                    ) {
                        commit(if (single) rule.copy(enabled = false) else rule.copy(weeks = rule.weeks - week), rule)
                    }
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
    var picking by rememberSaveable(state.origin, state.term) { mutableStateOf(false) }
    val manual = state.origin == ScheduleOrigin.MANUAL
    val imported = state.origin == ScheduleOrigin.ICS
    val rules = state.rules.items
    SubPageScaffold("课表规则", onBack) {
        SettingsSection("${state.term.label} · ${state.origin.title}") {
            SettingNavRow("添加自定义课程", "也可以点击课表空格，自动带入时间", onClick = onAdd)
            if (!manual) {
                SettingsRowDivider()
                SettingNavRow("按课程设置", if (picking) "收起课程列表" else "隐藏或修改本学期的同名课程") { picking = !picking }
            }
        }
        SettingsReveal(picking && !manual) {
            val names = remember(state.schedule) { state.schedule.courseNames() }
            SettingsSection(if (imported) "选择 ICS 课程" else "选择教务课程") {
                if (names.isEmpty()) {
                    if (imported) SettingsRow("暂无 ICS 课程", subtitle = "请在教学日历中检查课表来源")
                    else SettingsRow("暂无教务课程", subtitle = "请先刷新课表")
                }
                PagedRuleRows(names) { i, name ->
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
            if (rules.isEmpty()) SettingsRow("暂无规则", subtitle = when (state.origin) {
                ScheduleOrigin.SCHOOL -> "规则只影响本机课表，刷新教务数据后仍然有效。"
                ScheduleOrigin.MANUAL -> "添加自定义课程后，可在这里修改时间、调整周次或停用课程。"
                ScheduleOrigin.ICS -> "规则只作用于本学期的 ICS 课表。重新导入会清空这些规则。"
            })
            PagedRuleRows(rules) { i, rule ->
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
        val precedence = if (manual) "" else "隐藏优先于修改，单次修改优先于整门课修改。"
        RuleHint("点规则可编辑或删除。${precedence}规则随同账号的加密备份迁移。")
    }
}

/** Bound the number of cards even after browsing a large imported schedule to the end. */
@Composable
private fun <T> PagedRuleRows(items: List<T>, pageSize: Int = 24, row: @Composable (Int, T) -> Unit) {
    if (items.size <= pageSize) {
        for (index in items.indices) row(index, items[index])
        return
    }
    var page by rememberSaveable { mutableIntStateOf(0) }
    val current = page.coerceAtMost(items.lastIndex / pageSize)
    val first = current * pageSize
    val end = minOf(first + pageSize, items.size)
    val header = remember { BringIntoViewRequester() }
    val scope = rememberCoroutineScope()
    fun move(to: Int) {
        page = to
        scope.launch { header.bringIntoView() }
    }
    val controls: @Composable (Modifier) -> Unit = { modifier ->
        Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TopBarAction("上一页", first > 0) { move(current - 1) }
            Text(
                "${first + 1}–$end / ${items.size}",
                modifier = Modifier.weight(1f), textAlign = TextAlign.Center,
                style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            TopBarAction("下一页", end < items.size) { move(current + 1) }
        }
    }
    controls(Modifier.bringIntoViewRequester(header))
    for (index in first until end) row(index - first, items[index])
    controls(Modifier)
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
    // The cell already fixes the week and weekday. Single-occurrence rules use the original
    // title and starting slot, ignoring actual times, place and span. Additions have their own ID.
    val ambiguous = remember(state.origin, entries) {
        if (state.origin != ScheduleOrigin.ICS) emptySet() else entries.asSequence()
            .filter { it.customId == null }
            .groupingBy { it.originalName to it.slot }
            .eachCount().filterValues { it > 1 }.keys
    }
    SubPageScaffold("课程详情", onBack) {
        if (entries.isEmpty()) {
            if (state.refreshing) QueryPlaceholder("正在读取课表…", Modifier.padding(16.dp))
            else RuleHint("这节课已不在当前课表中")
        }
        if (entries.size > 1) RuleHint("这一格有 ${entries.size} 次课，实际时间见下方。")
        PagedRuleRows(entries, pageSize = 4) { _, entry ->
            val custom = entry.customId?.let { id -> state.rules.items.find { it.customId == id } }
            val imported = custom == null && state.origin == ScheduleOrigin.ICS
            val singleAllowed = !imported || (entry.originalName to entry.slot) !in ambiguous
            val weeks = remember(state.schedule, entry, custom) {
                custom?.weeks ?: state.schedule.weeksOf(entry.originalName, date.dayOfWeek.value, entry.slot)
            }
            val source = when {
                custom != null -> "自定义课程"
                imported -> "ICS 课程"
                else -> "教务课程"
            }
            SettingsSection(source) {
                SettingsRow(entry.name, subtitle = "$date  ${ruleDays[date.dayOfWeek.value - 1]} · 第${week}周")
                SettingsRowDivider()
                SettingsRow("上课时间", subtitle = "${entry.startTime} – ${entry.endTime} · ${slotText(entry.slot, entry.span)}")
                SettingsRow("上课地点", subtitle = entry.place.ifBlank { "未填写" })
                val arrangement = when {
                    custom != null -> "上课周次"
                    imported -> "ICS 周次 · 同名、同星期和起始节次"
                    else -> "教务安排 · 同一时段"
                }
                SettingsRow(arrangement, subtitle = weekText(weeks))
                if (entry.originalName != entry.name) {
                    SettingsRow(if (imported) "ICS 原名" else "教务名称", subtitle = entry.originalName)
                }
                if (entry.teacher.isNotBlank()) SettingsRow("教师", subtitle = entry.teacher)
                if (entry.note.isNotBlank()) SettingsRow("备注", subtitle = entry.note)
            }
            SettingsSection("快捷操作") {
                if (custom != null) {
                    SettingNavRow("编辑自定义课程", "修改信息、时间或周次") { onEdit(custom) }
                    SettingsRowDivider()
                    SettingActionRow("本周不显示", { onSkip(custom) })
                } else {
                    if (!singleAllowed) {
                        SettingsRow(
                            "无法单独编辑或隐藏这次课",
                            subtitle = "当天有多次同名课程排在第${entry.slot}节，单次规则无法区分。整门课程操作会影响本学期全部同名课程。",
                        )
                    }
                    for (whole in listOf(false, true)) {
                        if (!whole && !singleAllowed) continue
                        val edit = ScheduleRule.forCourse(entry, RuleKind.Edit, whole)
                        if (whole) SettingsRowDivider()
                        SettingNavRow(if (whole) "编辑整门课程" else "编辑本次课程", edit.rangeText()) {
                            onEdit(state.rules.items.find { it.id == edit.id } ?: edit)
                        }
                    }
                    if (singleAllowed) {
                        SettingsRowDivider()
                        SettingActionRow("仅隐藏这一次", { onHide(ScheduleRule.forCourse(entry, RuleKind.Hide, false)) })
                    }
                    SettingsRowDivider()
                    SettingActionRow("隐藏整门课程", { onHide(ScheduleRule.forCourse(entry, RuleKind.Hide, true)) })
                }
            }
        }
    }
}
