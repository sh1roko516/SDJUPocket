package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.sh1roko.sdjupocket.data.model.*
import com.sh1roko.sdjupocket.ui.component.*
import com.sh1roko.sdjupocket.ui.viewmodel.ScheduleUiState
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** Return weeks in the edited calendar, even if the other source started on a different Monday. */
internal fun ScheduleUiState.occupiedWeeks(
    layers: List<ScheduleProjection>, customId: String, weeks: Set<Int>, day: Int, start: Int, end: Int,
): Set<Int> {
    val from = calendar.slots.getOrNull(start - 1)?.first ?: return emptySet()
    val until = calendar.slots.getOrNull(end - 1)?.second ?: return emptySet()
    fun overlaps(entry: ScheduleEntry) = entry.startTime < until && entry.endTime > from
    return weeks.filterTo(sortedSetOf()) { week ->
        val date = semester.mondayOf(week).plusDays(day - 1L)
        rules.entriesOn(schedule, date).any {
            it.weekIndex == week && it.customId != customId && overlaps(it)
        } || layers.any { layer ->
            layer.origin != origin && layer.covers(date) && layer.entriesOn(date).any(::overlaps)
        }
    }
}

@Composable
internal fun ScheduleRuleEditor(
    rule: ScheduleRule,
    state: ScheduleUiState,
    week: Int,
    busy: Boolean,
    original: ScheduleRule?,
    onBack: () -> Unit,
    onSave: (ScheduleRule) -> Unit,
    onRemove: () -> Unit,
    layers: List<ScheduleProjection> = emptyList(),
) {
    val custom = rule.kind == RuleKind.Add
    val existing = original != null
    val stale = remember(state.rules, rule.id, original) {
        state.rules.items.find { it.id == rule.id } != original
    }
    val title = when {
        custom -> if (existing) "编辑自定义课程" else "添加自定义课程"
        rule.kind == RuleKind.Hide -> "隐藏课程"
        else -> "编辑课程信息"
    }
    var name by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(if (custom && !existing) "" else rule.name))
    }
    var place by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(rule.place.orEmpty())) }
    var teacher by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(rule.teacher)) }
    var note by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(rule.note)) }
    var enabled by rememberSaveable { mutableStateOf(rule.enabled) }
    var day by rememberSaveable { mutableIntStateOf(rule.weekday) }
    var start by rememberSaveable { mutableIntStateOf(rule.slot) }
    var end by rememberSaveable { mutableIntStateOf(rule.slot + rule.span - 1) }
    var selected by rememberSaveable { mutableStateOf(rule.weeks.toIntArray()) }
    val weeks = remember(selected) { selected.toSortedSet() }
    val total = maxOf(state.totalWeeks, rule.weeks.maxOrNull() ?: 0).coerceIn(1, 60)
    val slots = state.calendar.slots
    val slotLabels = remember(slots) { (1..slots.size).map(Int::toString) }
    val columns = minOf(slots.size, 6)
    val conflicts = remember(state.schedule, state.rules, state.origin, layers, day, weeks, start, end, enabled) {
        if (!custom || !enabled) emptySet()
        else state.occupiedWeeks(layers, rule.customId, weeks, day, start, end)
    }
    val problem = when {
        stale -> "这条规则已变更，请返回后重新打开"
        custom && (start !in 1..slots.size || end !in start..slots.size) -> "课表节次已变更，请重新选择"
        custom && name.text.isBlank() -> "请填写课程名称"
        custom && weeks.isEmpty() -> "请至少选择一个教学周"
        rule.kind == RuleKind.Edit &&
            listOf(name, place, teacher, note).all { it.text.isBlank() } -> "请至少填写一项修改"
        else -> null
    }
    InkScaffold(
        title = title, onBack = onBack, modifier = Modifier.imePadding(),
        actions = {
            TopBarAction(if (busy) "保存中" else "保存", enabled = problem == null && state.rulesReady, busy = busy) {
                onSave(rule.copy(
                    name = name.text.trim(), place = place.text.trim().ifEmpty { null },
                    teacher = teacher.text.trim(), note = note.text.trim(), enabled = enabled,
                    weekday = day, slot = start, span = end - start + 1, weeks = weeks,
                ))
            }
        },
    ) { insets ->
        PageContent(insets = insets, contentPadding = PaddingValues(bottom = 32.dp)) {
            RuleHint("${state.origin.title} · ${state.term.fullLabel} · ${state.semester.firstMonday} 起")
            if (stale) RuleHint("这条规则已变更。草稿仍可查看，请返回后重新打开。")
            if (!custom) {
                SettingsSection("应用范围") {
                    SettingsRow(rule.target, subtitle = rule.rangeText())
                }
            }
            if (rule.kind != RuleKind.Hide) {
                SettingsSection(if (custom) "课程信息" else "仅填写需要修改的内容") {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        RuleField(name, if (custom) "课程名称（必填）" else "显示名称", 512) { name = it }
                        RuleField(place, "上课地点", 512) { place = it }
                        RuleField(teacher, "任课教师", 80) { teacher = it }
                        RuleField(note, "备注", 500) { note = it }
                    }
                }
            }
            if (custom) {
                SettingsSection("上课时间") {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        RuleChoices(ruleDays.map { it.takeLast(1) }, 7, { it == day }) { day = it }
                        RuleCaption("开始节次 · ${slots.getOrNull(start - 1)?.first ?: "待选择"}")
                        RuleChoices(slotLabels, columns, { it == start }) {
                            val span = (end - start).coerceAtLeast(0)
                            start = it
                            end = minOf(slots.size, start + span)
                        }
                        RuleCaption("结束节次 · ${slots.getOrNull(end - 1)?.second ?: "待选择"}")
                        RuleChoices(slotLabels, columns, { it == end }, start) { end = it }
                    }
                }
                SettingsSection("教学周 · 已选 ${weeks.size} 周") {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        val presets = listOf(setOf(week), (1..total step 2).toSet(), (2..total step 2).toSet(), (1..total).toSet())
                        RuleChoices(listOf("第${week}周", "单周", "双周", "全学期"), 4, { weeks == presets[it - 1] }) {
                            selected = presets[it - 1].toIntArray()
                        }
                        RuleChoices((1..total).map(Int::toString), 6, { it in weeks }, multiple = true) {
                            selected = (if (it in weeks) weeks - it else weeks + it).toIntArray()
                        }
                        RuleCaption("${ruleDays[day - 1]} · ${slotText(start, end - start + 1)} · ${weekText(weeks)}")
                        AnimatedContent(
                            targetState = conflicts.takeIf { it.isNotEmpty() }?.let { weekText(it) },
                            contentKey = { it != null },
                            label = "schedule conflict",
                        ) { weeksText ->
                            if (weeksText != null) Text(
                                "${weeksText}已有课程，保存后可点开同一格查看所有课程。",
                                style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.error,
                            )
                        }
                    }
                }
            }
            if (existing && !stale) {
                SettingsSection("管理") {
                    SettingSwitchRow("启用规则", enabled, { enabled = it })
                    SettingsRowDivider()
                    SettingsRow("删除规则", onClick = onRemove)
                }
            }
            if (!stale) RuleHint(problem ?: "仅对当前课表来源生效，不会修改原始课程。")
        }
    }
}

@Composable
private fun RuleField(field: TextFieldValue, label: String, limit: Int, change: (TextFieldValue) -> Unit) {
    TextField(
        value = field, onValueChange = { if (it.text.length <= limit) change(it) },
        label = label, singleLine = true, modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun RuleCaption(label: String) {
    Text(label, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
}

/** One-based indexes match weekday, slot and teaching week numbers. */
@Composable
private fun RuleChoices(
    labels: List<String>, columns: Int, checked: (Int) -> Boolean, minimum: Int = 1,
    multiple: Boolean = false, select: (Int) -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    val shape = RoundedCornerShape(12.dp)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (row in labels.indices step columns) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for (column in 0 until columns) {
                    val index = row + column + 1
                    if (index > labels.size) {
                        Spacer(Modifier.weight(1f))
                        continue
                    }
                    val on = checked(index)
                    val selection = animateFloatAsState(
                        if (on) 1f else 0f, tween(165), label = "rule selection",
                    )
                    Box(
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).clip(shape)
                            .drawBehind {
                                drawRect(colors.primary.copy(alpha = 0.08f + 0.92f * selection.value))
                            }
                            .then(
                                if (multiple) Modifier.toggleable(on, role = Role.Checkbox) { select(index) }
                                else Modifier.selectable(on, enabled = index >= minimum, role = Role.RadioButton) { select(index) },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(labels[index - 1], style = MiuixTheme.textStyles.footnote1,
                            color = when {
                                on -> colors.onPrimary
                                index < minimum -> colors.onSurface.copy(alpha = 0.28f)
                                else -> colors.onSurface
                            })
                    }
                }
            }
        }
    }
}
