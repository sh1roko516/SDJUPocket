package com.sh1roko.sdjupocket.ui.screen

import android.app.TimePickerDialog
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.sh1roko.sdjupocket.automation.*
import com.sh1roko.sdjupocket.modules.ModuleSnapshot
import com.sh1roko.sdjupocket.ui.component.*
import java.time.Instant
import java.time.ZoneId
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** A save clears the prior projection, but the account may already have consumed today's run. */
internal fun Routine.statusText(
    state: ReminderState, clock: RoutineClock, zone: ZoneId, available: Boolean, notifications: Boolean,
): String? {
    val last = state.routineRecords[id]
    val history = last?.copy(nextAt = null)?.description(zone)
    if (!enabled || state.settings.paused || !available) return history
    if (action == RoutineAction.NOTIFY && !notifications) {
        return history ?: ReminderReason.PERMISSION.label
    }
    if (clock.now < state.evaluatedAt) return ReminderReason.CLOCK_ROLLBACK.label
    val consumed = state.routineRuns[id]?.let { it >= clock.dayStart } == true
    val due = clock.due(this)
    val plan = if (!consumed && due != null && (last == null || last.at < due)) {
        "已到点，等待检查"
    } else {
        val next = last?.nextAt?.takeIf { it > clock.now && (!consumed || it >= clock.midnight) }
            ?: clock.next(this, skipToday = consumed)
        "预计下次检查 " + reminderTime.withZone(zone).format(Instant.ofEpochMilli(next))
    }
    return listOfNotNull(history, plan).joinToString("\n")
}

@Composable
internal fun RoutineList(
    state: ReminderState, modules: ModuleSnapshot, zone: ZoneId, clock: RoutineClock,
    notifications: Boolean, enabled: Boolean, onEdit: (Routine?) -> Unit,
) {
    val rules = state.settings.routines
    SettingsSection("定时自动化") {
        if (rules.size < Routine.MAX_RULES) {
            SettingNavRow(
                "添加自动化",
                if (rules.isEmpty()) "例如每天晚上九点检查明天第一节是否有课" else null,
            ) { if (enabled) onEdit(null) }
        } else SettingsRow("已达 ${Routine.MAX_RULES} 条上限", subtitle = "删除一条后可以继续添加")
        for (rule in rules) key(rule.id) {
            SettingsRowDivider()
            val available = rule.available(modules)
            val status = when {
                !rule.enabled -> "未启用"
                state.settings.paused -> "已暂停"
                !available -> "来源不可用"
                else -> "已启用"
            }
            val description = buildString {
                append(rule.summary()).append(" → ").append(rule.action.label)
                rule.statusText(state, clock, zone, available, notifications)?.let { append('\n').append(it) }
            }
            SettingNavRow("${rule.days.repeatLabel()} ${rule.timeLabel}", description, value = status) {
                if (enabled) onEdit(rule)
            }
        }
    }
}

@Composable
internal fun RoutineEditor(
    draft: RoutineDraft, state: ReminderState, modules: ModuleSnapshot, zone: ZoneId,
    clock: RoutineClock, notifications: Boolean,
    enabled: Boolean, saving: Boolean, checking: Boolean,
    permission: @Composable () -> Unit, trial: RoutineTrial?, back: () -> Unit,
    onSave: (ReminderSettings) -> Unit, onTrial: (Routine) -> Unit,
) {
    val focus = LocalFocusManager.current
    val saved = state.settings
    val conflict = draft.conflict(saved)
    val rule = draft.rule
    val problem = draft.problem
    val creating = draft.original == null
    InkScaffold(
        title = if (creating) "新建自动化" else "编辑自动化",
        onBack = back, modifier = Modifier.imePadding(),
        actions = {
            TopBarAction(
                "保存", enabled && (creating || draft.changed) && conflict == null && problem == null, busy = saving,
            ) {
                focus.clearFocus()
                onSave(draft.applyTo(saved))
            }
        },
    ) { insets ->
        PageContent(insets, contentPadding = PaddingValues(bottom = 24.dp)) {
            if (conflict != null) RoutineWarning(conflict)
            SettingsSection("触发时间 · ${zone.reminderLabel}") {
                SettingSwitchRow(
                    "启用自动化", rule.enabled, { draft.form = draft.form.copy(enabled = it) },
                    subtitle = when {
                        saved.paused -> "全部提醒已暂停，恢复后才会执行。"
                        !rule.enabled -> "可以先试算并保存，启用后才会执行。"
                        else -> "每个选中日最多执行一次。允许延迟一小时，跨日跳过。"
                    },
                    enabled = enabled,
                )
                SettingsRowDivider()
                RoutineSchedule(draft, enabled)
            }
            RoutineConditions(draft, modules, enabled)
            if (problem != null) RoutineWarning(problem)
            SettingsSection("执行动作") {
                for (action in RoutineAction.entries) {
                    if (action.ordinal > 0) SettingsRowDivider()
                    SettingChoiceRow(
                        action.label, rule.action == action,
                        onClick = { if (enabled) draft.form = draft.form.copy(action = action) },
                        subtitle = when (action) {
                            RoutineAction.NOTIFY -> "点通知查看首个满足条件的项目。按上方条件顺序选择。"
                            RoutineAction.RECORD -> "在本页查看最近一次检查结果，无需通知权限。"
                        },
                    )
                }
                SettingsReveal(rule.action == RoutineAction.NOTIFY) {
                    SettingsRowDivider()
                    permission()
                }
            }
            SettingsSection("仅试算") {
                SettingsRow(
                    "如果现在到点",
                    subtitle = "按当前缓存判断条件，忽略日期、暂停、通知权限和执行记录。不保存或发送通知。",
                )
                SettingsReveal(trial != null) {
                    if (trial != null) {
                        SettingsRowDivider()
                        SettingsRow(
                            "试算结果", subtitle = trial.description(zone, rule.available(modules)),
                            modifier = Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
                        )
                    }
                }
                Button(
                    onClick = { focus.clearFocus(); onTrial(rule) },
                    enabled = enabled && problem == null,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    BusyButtonText(checking, if (trial == null) "试算" else "重新试算", "正在试算…")
                }
            }
            if (!creating && conflict == null) {
                SettingsSection("管理") {
                    val original = requireNotNull(draft.original)
                    val status = original.statusText(state, clock, zone, original.available(modules), notifications)
                    SettingsRow("检查状态 · 已保存的规则", subtitle = status ?: "尚未检查")
                    SettingsRowDivider()
                    val remove = confirmAction(
                        "删除这条自动化？", "将移除此规则并放弃未保存的更改，其他规则不受影响。", "删除",
                    ) { if (enabled) onSave(draft.applyTo(saved, remove = true)) }
                    SettingActionRow("删除自动化", { if (enabled) remove() }, danger = true)
                }
            }
        }
    }
}

private fun RoutineTrial.description(zone: ZoneId, available: Boolean) = buildString {
    append(reason.label)
    for (condition in RoutineCondition.entries) if (condition in matches) {
        val status = when (matches[condition]) {
            true -> "满足"
            false -> "不满足"
            null -> "暂无有效数据"
        }
        append('\n').append(condition.label).append(" · ").append(status)
    }
    if (available) append("\n下次计划 ").append(reminderTime.withZone(zone).format(Instant.ofEpochMilli(nextAt)))
}

@Composable
private fun RoutineWarning(text: String) {
    Text(
        text, color = MiuixTheme.colorScheme.error, style = MiuixTheme.textStyles.footnote1,
        modifier = Modifier.padding(horizontal = 28.dp, vertical = 10.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RoutineSchedule(draft: RoutineDraft, enabled: Boolean) {
    val context = LocalContext.current
    val form = draft.form
    var picking by remember { mutableStateOf(false) }
    var repeating by rememberSaveable { mutableStateOf(false) }
    SettingValueRow("时间", form.timeLabel, onClick = { if (enabled) picking = true })
    SettingsRowDivider()
    SettingNavRow("重复", subtitle = form.days.repeatLabel()) { if (enabled) repeating = true }
    if (picking && enabled) DisposableEffect(context) {
        val dialog = TimePickerDialog(context, { _, hour, minute ->
            draft.form = draft.form.copy(minute = hour * 60 + minute)
        }, form.minute / 60, form.minute % 60, true)
        dialog.setTitle("执行时间")
        dialog.setOnDismissListener { picking = false }
        dialog.show()
        onDispose { dialog.dismiss() }
    }
    if (repeating && enabled) WorkspaceDialog("重复日期", dismiss = { repeating = false }) {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            for (preset in listOf(1..7, 1..5, 6..7)) {
                TopBarAction(preset.toSet().repeatLabel()) { draft.form = draft.form.copy(days = preset.toSet()) }
            }
        }
        for (day in 1..7) {
            SettingsRowDivider()
            SettingSwitchRow(setOf(day).repeatLabel(), day in form.days, { check ->
                val days = draft.form.days
                draft.form = draft.form.copy(days = if (check) days + day else days - day)
            })
        }
    }
}

@Composable
private fun RoutineConditions(draft: RoutineDraft, modules: ModuleSnapshot, enabled: Boolean) {
    val form = draft.form
    val focus = LocalFocusManager.current
    SettingsSection("检查条件") {
        SettingsReveal(form.conditions.size > 1) {
            SegmentedTextSwitch(
                listOf("全部满足", "任一满足"), if (form.all) 0 else 1,
                { draft.form = draft.form.copy(all = it == 0) },
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                equalWidth = true, enabled = enabled,
            )
        }
        for (condition in RoutineCondition.entries) {
            if (condition.ordinal > 0) SettingsRowDivider()
            val source = condition.kind.sourceModule
            val help = when {
                !modules.supported(source) -> "当前学校不提供此数据。"
                !modules.enabled(source) -> "请在内置组件中启用“${source.title}”。"
                condition == RoutineCondition.LOW -> "使用最近 48 小时内的读数。无需先发生电量下降。"
                else -> null
            }
            SettingSwitchRow(
                condition.label, condition in form.conditions, { checked ->
                    val previous = draft.form.conditions
                    draft.form = draft.form.copy(conditions = if (checked) previous + condition else previous - condition)
                }, subtitle = help, enabled = enabled,
            )
        }
        SettingsReveal(RoutineCondition.LOW in form.conditions) {
            TextField(
                value = draft.threshold, onValueChange = { if (it.length <= 16) draft.threshold = it },
                label = "电量阈值（度）", singleLine = true, enabled = enabled,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            )
        }
    }
}
