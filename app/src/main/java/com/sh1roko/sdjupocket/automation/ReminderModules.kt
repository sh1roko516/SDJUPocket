package com.sh1roko.sdjupocket.automation

import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleSnapshot

/** Resolve the event's stable source ID without making the rule engine depend on the app catalog. */
internal val ReminderKind.sourceModule: Builtin
    get() = Builtin.entries.single { it.id == source }

/** Keep rules for other schools intact, including when changing settings for a visible rule. */
internal fun ModuleSnapshot.supportedReminders() = ReminderKind.entries.filter { supported(it.sourceModule) }

internal fun ReminderSettings.activeSources(modules: ModuleSnapshot): Set<ReminderKind> =
    ReminderKind.entries.filterTo(mutableSetOf()) { shouldRead(it, modules) }

/** Trial state is valid only for the same uninterrupted activation of this source. */
internal fun ReminderKind.trialActivation(modules: ModuleSnapshot): Any? =
    sourceModule.takeIf(modules::enabled)?.let(modules::activation)

internal fun Routine.available(modules: ModuleSnapshot): Boolean =
    if (all) conditions.all { modules.enabled(it.kind.sourceModule) }
    else conditions.any { modules.enabled(it.kind.sourceModule) }

/** A timer reads only the sources of currently due rules, independently of the three legacy switches. */
internal fun ReminderSettings.dueSources(clock: RoutineClock, modules: ModuleSnapshot): Set<ReminderKind> = buildSet {
    if (!paused) for (rule in routines) {
        if (!rule.enabled || !rule.valid || !rule.available(modules) || clock.due(rule) == null) continue
        for (condition in rule.conditions) if (modules.enabled(condition.kind.sourceModule)) add(condition.kind)
    }
}
