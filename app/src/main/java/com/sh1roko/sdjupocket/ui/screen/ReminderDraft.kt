package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import com.sh1roko.sdjupocket.automation.ReminderKind
import com.sh1roko.sdjupocket.automation.ReminderRule
import com.sh1roko.sdjupocket.automation.ReminderSettings

internal val ReminderKind.title get() = when (this) {
    ReminderKind.COURSE -> "上课提醒"
    ReminderKind.HOMEWORK -> "作业截止提醒"
    ReminderKind.ELECTRICITY -> "宿舍电量提醒"
}

internal fun Double.degrees() = toBigDecimal().stripTrailingZeros().toPlainString()

// Keep incomplete inputs as text. Neither preview nor save may silently reuse a previous valid number.
internal class ReminderDraft(val kind: ReminderKind, val original: ReminderRule) {
    var enabled by mutableStateOf(original.enabled)
    var quiet by mutableStateOf(original.quietStart != null)
    var start by mutableIntStateOf(original.quietStart ?: 22 * 60)
    var end by mutableIntStateOf(original.quietEnd ?: 7 * 60)
    var limit by mutableStateOf(original.dailyLimit.toString())
    var threshold by mutableStateOf(original.threshold.degrees())
    var hysteresis by mutableStateOf(original.hysteresis.degrees())

    val rule: ReminderRule get() = original.copy(
        enabled = enabled,
        quietStart = start.takeIf { quiet },
        quietEnd = end.takeIf { quiet },
        dailyLimit = limit.takeIf { it.all(Char::isDigit) }?.toIntOrNull() ?: 0,
        threshold = threshold.decimal(),
        hysteresis = hysteresis.decimal(),
    )

    private fun String.decimal() = takeIf { all { it in '0'..'9' || it == '.' } }
        ?.toDoubleOrNull() ?: Double.NaN

    val problem: String? get() {
        val value = rule
        return when {
            !(value.threshold > 0 && value.threshold <= 10_000) -> "提醒阈值应大于 0 且不超过 10000 度"
            value.hysteresis !in 0.0..10_000.0 -> "回差应在 0 到 10000 度之间"
            value.dailyLimit !in 1..50 -> "每日上限应为 1 到 50 之间的整数"
            quiet && start == end -> "静默开始和结束时间不能相同"
            !value.valid -> "请检查规则设置"
            else -> null
        }
    }

    // A trial evaluates this rule alone, even if it or all reminders are currently off.
    fun trial() = ReminderSettings().withRule(kind, rule.copy(enabled = true))

    companion object {
        // The baseline must survive rotation alongside the edits to detect changes in another window.
        val saver = listSaver<ReminderDraft, Any>(
            save = { draft ->
                with(draft.original) {
                    listOf(
                        draft.kind.name, enabled, quietStart ?: -1, quietEnd ?: -1, dailyLimit, threshold, hysteresis,
                        draft.enabled, draft.quiet, draft.start, draft.end, draft.limit, draft.threshold, draft.hysteresis,
                    )
                }
            },
            restore = {
                val original = ReminderRule(
                    enabled = it[1] as Boolean, quietStart = (it[2] as Int).takeIf { m -> m >= 0 },
                    quietEnd = (it[3] as Int).takeIf { m -> m >= 0 }, dailyLimit = it[4] as Int,
                    threshold = it[5] as Double, hysteresis = it[6] as Double,
                )
                ReminderDraft(ReminderKind.valueOf(it[0] as String), original).apply {
                    enabled = it[7] as Boolean
                    quiet = it[8] as Boolean
                    start = it[9] as Int
                    end = it[10] as Int
                    limit = it[11] as String
                    threshold = it[12] as String
                    hysteresis = it[13] as String
                }
            },
        )
    }
}
