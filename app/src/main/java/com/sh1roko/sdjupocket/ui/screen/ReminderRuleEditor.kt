package com.sh1roko.sdjupocket.ui.screen

import android.app.TimePickerDialog
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.sh1roko.sdjupocket.automation.ReminderKind
import com.sh1roko.sdjupocket.automation.ReminderRecord
import com.sh1roko.sdjupocket.automation.ReminderSettings
import com.sh1roko.sdjupocket.automation.sourceModule
import com.sh1roko.sdjupocket.ui.component.*
import java.time.LocalTime
import java.time.ZoneId
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun ReminderRuleEditor(
    draft: ReminderDraft,
    settings: ReminderSettings,
    zone: ZoneId,
    enabled: Boolean,
    saving: Boolean,
    permission: @Composable () -> Unit,
    trial: ReminderRecord?,
    back: () -> Unit,
    onSave: () -> Unit,
    onTrial: (() -> Unit)?,
) {
    val focus = LocalFocusManager.current
    val saved = settings.rule(draft.kind)
    val changed = saved != draft.rule
    val conflict = changed && saved != draft.original
    val problem = draft.problem
    InkScaffold(
        title = draft.kind.title, onBack = back, modifier = Modifier.imePadding(),
        actions = {
            TopBarAction("保存", enabled && changed && !conflict && problem == null, busy = saving) {
                focus.clearFocus()
                onSave()
            }
        },
    ) { insets ->
        PageContent(insets, contentPadding = PaddingValues(bottom = 24.dp)) {
            if (conflict) {
                EditorWarning("这条规则已在其他窗口更改。为避免覆盖，请返回并重新打开规则。")
            }
            SettingsSection("触发条件") {
                SettingSwitchRow(
                    "启用规则", draft.enabled, { draft.enabled = it }, enabled = enabled,
                    subtitle = when {
                        onTrial == null -> "“${draft.kind.sourceModule.title}”已停用。仍可保存设置，模块停用期间不会发送提醒。"
                        settings.paused -> "全部提醒已暂停，恢复后才会发送通知"
                        draft.enabled -> "保存后会检查本机数据，符合条件时发送通知"
                        else -> null
                    },
                )
                SettingsRowDivider()
                when (draft.kind) {
                    ReminderKind.COURSE -> SettingsRow(
                        "上课前 15 分钟", subtitle = "仅提醒课表中未隐藏的课程，每次上课只提醒一次。",
                    )
                    ReminderKind.HOMEWORK -> SettingsRow(
                        "距截止不足 24 小时", subtitle = "仅提醒截止时间明确的未交作业。相同作业和截止时间只提醒一次。",
                    )
                    ReminderKind.ELECTRICITY -> PowerTrigger(draft, enabled)
                }
            }
            SettingsSection("本机通知 · ${zone.reminderLabel}") {
                permission()
                SettingsRowDivider()
                QuietHours(draft, enabled)
                NumberInput("每日上限（1–50 条）", draft.limit, enabled, decimal = false) { draft.limit = it }
                SettingsRow("延后检查", subtitle = "静默结束或次日恢复额度后再检查，过期事项会跳过。")
            }
            if (problem != null) EditorWarning(problem)
            SettingsSection("仅试算") {
                SettingsRow(
                    "假设已启用此规则并解除暂停",
                    subtitle = if (onTrial == null) "请先在内置组件中启用“${draft.kind.sourceModule.title}”再试算。"
                    else "只读取本机数据，不会保存更改或发送通知。",
                )
                if (trial != null) {
                    SettingsRowDivider()
                    SettingsRow(
                        "试算结果 · ${zone.reminderLabel}",
                        modifier = Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
                        subtitle = trial.description(zone) + if (trial.nextAt == null) "\n暂无下次检查时间" else "",
                    )
                }
                Button(
                    onClick = {
                        focus.clearFocus()
                        onTrial?.invoke()
                    },
                    enabled = enabled && problem == null && onTrial != null,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                ) { Text(if (trial == null) "试算" else "重新试算") }
            }
        }
    }
}

@Composable
private fun PowerTrigger(draft: ReminderDraft, enabled: Boolean) {
    SettingsRow("剩余电量低于阈值", subtitle = "仅在电量从阈值上方降到下方时提醒。首次读数偏低不会触发。")
    NumberInput("提醒阈值（度）", draft.threshold, enabled) { draft.threshold = it }
    NumberInput("恢复回差（度）", draft.hysteresis, enabled) { draft.hysteresis = it }
    val rule = draft.rule
    if (rule.threshold > 0 && rule.threshold <= 10_000 && rule.hysteresis in 0.0..10_000.0) {
        val recovery = if (rule.hysteresis == 0.0) "高于 ${rule.threshold.degrees()}" else {
            val target = rule.threshold.toBigDecimal() + rule.hysteresis.toBigDecimal()
            "恢复至 ${target.stripTrailingZeros().toPlainString()}"
        }
        SettingsRow("再次提醒", subtitle = "电量需先${recovery} 度，再降至 ${rule.threshold.degrees()} 度以下。")
    }
}

@Composable
private fun NumberInput(
    label: String,
    value: String,
    enabled: Boolean,
    decimal: Boolean = true,
    onChange: (String) -> Unit,
) {
    val focus = LocalFocusManager.current
    TextField(
        value = value,
        onValueChange = { if (it.length <= 16) onChange(it) },
        label = label,
        singleLine = true,
        enabled = enabled,
        keyboardOptions = KeyboardOptions(
            keyboardType = if (decimal) KeyboardType.Decimal else KeyboardType.Number,
            imeAction = ImeAction.Done,
        ),
        keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
    )
}

private fun minutesText(minutes: Int) = LocalTime.of(minutes / 60, minutes % 60).toString()

@Composable
private fun QuietHours(draft: ReminderDraft, enabled: Boolean) {
    val context = LocalContext.current
    var pickingStart by remember { mutableStateOf<Boolean?>(null) }
    SettingSwitchRow("静默时段", draft.quiet, { draft.quiet = it }, enabled = enabled)
    SettingsReveal(draft.quiet) {
        SettingsRowDivider()
        SettingValueRow("开始", minutesText(draft.start), onClick = { if (enabled) pickingStart = true })
        SettingsRowDivider()
        val end = (if (draft.end < draft.start) "次日 " else "") + minutesText(draft.end)
        SettingValueRow("结束", end, onClick = { if (enabled) pickingStart = false })
    }
    pickingStart?.let { start ->
        DisposableEffect(context, start) {
            val minutes = if (start) draft.start else draft.end
            val dialog = TimePickerDialog(context, { _, h, m ->
                if (start) draft.start = h * 60 + m else draft.end = h * 60 + m
            }, minutes / 60, minutes % 60, true)
            dialog.setTitle(if (start) "静默开始时间" else "静默结束时间")
            dialog.setOnDismissListener { pickingStart = null }
            dialog.show()
            onDispose { dialog.dismiss() }
        }
    }
}

@Composable
private fun EditorWarning(message: String) {
    Text(
        message, color = MiuixTheme.colorScheme.error, style = MiuixTheme.textStyles.footnote1,
        modifier = Modifier.padding(horizontal = 28.dp, vertical = 10.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
    )
}
