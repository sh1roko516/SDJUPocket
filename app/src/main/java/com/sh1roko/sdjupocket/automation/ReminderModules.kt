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
