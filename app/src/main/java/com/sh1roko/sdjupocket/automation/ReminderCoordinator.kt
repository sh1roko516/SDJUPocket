package com.sh1roko.sdjupocket.automation

import android.app.NotificationManager
import android.content.Context
import com.sh1roko.sdjupocket.data.local.CampusDataChanges
import com.sh1roko.sdjupocket.di.ServiceLocator
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Serialized across settings, restore, alarm and data changes. No network or per-rule timers. */
internal class ReminderCoordinator(context: Context, private val owner: String, private val generation: Long) {
    private val app = context.applicationContext
    private val session = ServiceLocator.sessionStore
    private val school = ServiceLocator.schoolChanges.value
    val zone = ServiceLocator.schoolCalendar.zone
    private val store = ReminderStore.create(app) { publish -> current { school.commit(publish) } }
    private val notifications = ReminderNotifications(app)

    private fun <T> account(block: () -> T): T = session.accounts.commit(generation) {
        require(owner.isNotBlank() && session.isLoggedIn && session.loginName == owner) { "当前账号已变更" }
        block()
    }

    private fun <T> current(block: () -> T): T = account {
        school.check()
        block()
    }

    private suspend fun <T> serialized(block: suspend () -> T): T = withContext(Dispatchers.IO) {
        lock.withLock {
            current { }
            block().also { current {} }
        }
    }

    private fun projection() = store.read(owner).forSchool(school.source.id)

    suspend fun read(): ReminderState = serialized { projection() }

    suspend fun exportSettings(): ReminderSettings? = read().settings.takeUnless { it == ReminderSettings() }

    // Serialize database restoration with alarm and foreground checks. The data layer may
    // emit several invalidations while the old rules still exist on disk.
    suspend fun <T> duringRestore(merge: suspend ((ReminderSettings) -> Unit) -> T) = serialized {
        merge { settings ->
            store.saveSettings(owner, settings.disabled())
            CampusDataChanges.notifyChanged()
        }
    }

    suspend fun save(expected: ReminderSettings, settings: ReminderSettings): ReminderState = serialized {
        require(settings.valid) { "请检查提醒规则" }
        require(store.read(owner).settings == expected) { "设置已更改，请重新打开本地提醒" }
        val saved = store.saveSettings(owner, settings).forSchool(school.source.id)
        // A committed edit survives the editor and the account can change while sources are read.
        // Dispatch from the application observer even if this screen is already gone.
        CampusDataChanges.notifyChanged()
        saved
    }

    suspend fun preview(settings: ReminderSettings): ReminderResult = serialized {
        runCheck(projection().copy(settings = settings), true)
    }

    /** Explicit trial reads this draft's local inputs only. No settings, alarms or receipts are touched. */
    suspend fun previewRoutine(rule: Routine): RoutineTrial = serialized {
        require(rule.valid) { "请检查自动化规则" }
        val modules = ServiceLocator.modules.current
        require(modules.services.school == school.source.id) { "学校已变更，请重新打开提醒设置" }
        val revision = CampusDataChanges.revision
        val clock = RoutineClock(System.currentTimeMillis(), zone)
        val sources = rule.conditions.mapTo(mutableSetOf()) { it.kind }
        val inputs = reminderInputs(owner, generation, school, modules, clock.now, sources, zone)
        val result = RoutineEngine.trial(rule, inputs, clock)
        require(modules === ServiceLocator.modules.current && revision == CampusDataChanges.revision) {
            "数据已变更，请重新试算"
        }
        result
    }

    suspend fun refresh(): ReminderState = serialized {
        val result = runCheck(store.read(owner), false)
        result.state.copy(last = result.records, routineRecords = result.routineRecords)
    }

    private suspend fun runCheck(previous: ReminderState, preview: Boolean): ReminderResult {
        val state = previous.forSchool(school.source.id)
        val modules = ServiceLocator.modules.current
        require(modules.services.school == school.source.id) { "学校已变更，请重新打开提醒设置" }
        val settings = state.settings
        val revision = CampusDataChanges.revision
        val active = settings.activeSources(modules)
        fun <T> guarded(block: () -> T): T = current {
            ServiceLocator.modules.withSnapshot { actual ->
                require(actual === modules && CampusDataChanges.revision == revision) { "数据已变更，请重试" }
                school.commit(block)
            }
        }
        val blocked = settings.routines.filterNot { it.available(modules) }.mapTo(mutableSetOf()) { it.id }
        val hasTimers = !settings.paused && settings.routines.any { it.enabled && it.valid && it.id !in blocked }
        if (!preview && active.isEmpty() && !hasTimers) {
            // A school without these services must not advance the account's execution cursors.
            val obsolete = notifications.inbox()
            guarded {
                notifications.schedule(null)
                notifications.cancel(obsolete)
            }
            return ReminderResult(state, state.last.mapValues { it.value.copy(nextAt = null) })
        }
        val before = RoutineClock(System.currentTimeMillis(), zone)
        val needed = active + settings.dueSources(before, modules)
        var input = reminderInputs(owner, generation, school, modules, before.now, needed, zone)
        val now = System.currentTimeMillis()
        val clock = RoutineClock(now, zone)
        // A read begun before a timer or campus midnight may lack an entire source or date.
        val due = settings.dueSources(clock, modules)
        if (before.today != clock.today || !needed.containsAll(due)) {
            input = reminderInputs(owner, generation, school, modules, now, active + due, zone)
        }
        if (blocked.isNotEmpty()) input = input.copy(blockedRoutines = blocked)
        val allowed = notificationsAllowed(app)
        val inbox = if (preview) null else notifications.inbox()
        if (!preview && !inbox.isNullOrEmpty()) {
            val obsolete = notifications.obsolete(inbox, reminderDigest(owner), active, input, settings, clock)
            if (obsolete.isNotEmpty()) guarded { notifications.cancel(obsolete) }
        }
        // The normal write checks the whole input snapshot at atomic rename. Already
        // delivered notifications belong to this account even when its school changes.
        val result = ReminderReceipts.run(previous, now, recover = {
            ReminderStore.create(app) { publish -> account(publish) }.save(owner, it)
        }) { receipts ->
            val evaluation = ReminderEngine.evaluate(
                owner, state, input, now, zone = zone,
                notificationsAllowed = allowed, preview = preview, receipts = receipts,
            ) { action ->
                guarded {
                    val enabled = if (action.condition == null) action.kind in active else action.kind in due
                    enabled && notifications.send(action, now, input, zone)
                }
            }
            val checked = if (allowed) evaluation else {
                val records = evaluation.records.mapValues { (_, record) ->
                    if (record.nextAt == null) record else record.copy(reason = ReminderReason.PERMISSION, nextAt = null)
                }
                evaluation.copy(state = evaluation.state.copy(last = records), records = records)
            }
            if (!preview && settings.active && checked.state != state) {
                ReminderStore.create(app) { publish -> guarded(publish) }.save(owner, checked.state)
                persisted.tryEmit(Unit)
            }
            checked
        }
        if (preview) return guarded { result }
        // Record-only rules keep their next alarm even with notification permission revoked.
        val at = reminderWakeAt(result.nextAt, allowed && ReminderKind.COURSE in active, now, zone)
        guarded { notifications.schedule(at) }
        return result
    }

    companion object {
        const val CHANNEL = "reminders-v1"
        private val lock = Mutex()

        // No identity or result leaves the account lock. The foreground screen re-reads its own state.
        private val persisted = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
        val evaluations = persisted.asSharedFlow()

        fun notificationsAllowed(context: Context): Boolean {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return false
            return manager.areNotificationsEnabled() &&
                manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
        }

        suspend fun dispatch(context: Context) {
            val session = ServiceLocator.sessionStore
            val generation = session.generation
            val account = session.loginName
            if (!session.isLoggedIn || account.isBlank()) {
                lock.withLock {
                    session.accounts.commit(generation) {
                        if (!session.isLoggedIn) ReminderNotifications(context).apply {
                            clear()
                            schedule(null)
                        }
                    }
                }
                return
            }
            ReminderCoordinator(context, account, generation).refresh()
        }
    }
}

internal fun reminderWakeAt(
    next: Long?, courses: Boolean, now: Long, zone: ZoneId = ReminderEngine.DEFAULT_ZONE,
): Long? {
    // Day rollover may introduce a new course even when the current window is empty.
    val tomorrow = if (courses) Instant.ofEpochMilli(now).atZone(zone)
        .toLocalDate().plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() else null
    return listOfNotNull(next, tomorrow).minOrNull()?.coerceAtLeast(now + 30_000L)
}
