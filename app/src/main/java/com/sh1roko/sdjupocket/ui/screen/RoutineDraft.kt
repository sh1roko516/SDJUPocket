package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import com.sh1roko.sdjupocket.automation.ReminderSettings
import com.sh1roko.sdjupocket.automation.Routine
import com.sh1roko.sdjupocket.automation.RoutineAction
import com.sh1roko.sdjupocket.automation.RoutineCondition
import java.time.LocalTime

private const val WEEK = "一二三四五六日"

internal fun Set<Int>.repeatLabel() = when (this) {
    (1..7).toSet() -> "每天"
    (1..5).toSet() -> "周一至周五"
    setOf(6, 7) -> "周末"
    emptySet<Int>() -> "请选择星期"
    else -> sorted().joinToString("、") { "周${WEEK[it - 1]}" }
}

internal val Routine.timeLabel get() = LocalTime.of(minute / 60, minute % 60).toString()

internal fun Routine.summary(): String {
    val join = if (all) " 且 " else " 或 "
    return RoutineCondition.entries.filter { it in conditions }.joinToString(join) {
        if (it == RoutineCondition.LOW) "剩余电量低于 ${threshold.degrees()} 度" else it.label
    }
}

/** Keep the identity and edit baseline across recreation, including an unsaved new rule. */
internal class RoutineDraft(val original: Routine?, private val initial: Routine = original ?: Routine()) {
    var form by mutableStateOf(initial)
    var threshold by mutableStateOf(initial.threshold.degrees())
    val rule: Routine get() {
        if (RoutineCondition.LOW !in form.conditions) return form
        val value = threshold.takeIf { text -> text.all { it in '0'..'9' || it == '.' } }?.toDoubleOrNull()
        return form.copy(threshold = value ?: Double.NaN)
    }
    val changed get() = rule != initial
    val problem: String? get() = when {
        form.days.isEmpty() -> "请至少选择一周中的一天"
        form.conditions.isEmpty() -> "请至少选择一个条件"
        !(rule.threshold > 0 && rule.threshold <= 10_000) -> "电量阈值应大于 0 且不超过 10000 度"
        !rule.valid -> "请检查自动化设置"
        else -> null
    }

    fun conflict(settings: ReminderSettings): String? = when {
        settings.routines.find { it.id == initial.id } != original ->
            "这条自动化已在其他窗口更改或删除。请返回后重新打开。"
        original == null && settings.routines.size >= Routine.MAX_RULES ->
            "自动化已达到 ${Routine.MAX_RULES} 条上限。请返回后移除一条再添加。"
        else -> null
    }

    fun applyTo(settings: ReminderSettings, remove: Boolean = false): ReminderSettings {
        require(conflict(settings) == null)
        val updated = when {
            remove -> settings.routines - requireNotNull(original)
            original == null -> settings.routines + rule
            else -> settings.routines.map { if (it.id == original.id) rule else it }
        }
        require(remove || rule.valid)
        return settings.copy(routines = updated)
    }

    companion object {
        val saver = listSaver<RoutineDraft?, Any>(
            save = { draft ->
                if (draft == null) emptyList() else buildList {
                    add(draft.original != null)
                    add(draft.initial.id)
                    add(draft.initial.threshold)
                    add(draft.threshold)
                    for (item in listOf(draft.initial, draft.form)) {
                        add(item.enabled)
                        add(item.minute)
                        add(item.days.joinToString(","))
                        add(item.conditions.joinToString(",") { it.name })
                        add(item.all)
                        add(item.action.name)
                    }
                }
            },
            restore = { values ->
                fun field(index: Int) = (values[index] as String).split(',').filter { it.isNotEmpty() }
                fun read(index: Int) = Routine(
                    id = values[1] as String, threshold = values[2] as Double,
                    enabled = values[index] as Boolean, minute = values[index + 1] as Int,
                    days = field(index + 2).map { it.toInt() }.toSet(),
                    conditions = field(index + 3).map { RoutineCondition.valueOf(it) }.toSet(),
                    all = values[index + 4] as Boolean, action = RoutineAction.valueOf(values[index + 5] as String),
                )
                val initial = read(4)
                RoutineDraft(initial.takeIf { values[0] as Boolean }, initial).apply {
                    form = read(10)
                    threshold = values[3] as String
                }
            },
        )
    }
}
