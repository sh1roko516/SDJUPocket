package com.sh1roko.sdjupocket.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.util.Log
import com.sh1roko.sdjupocket.data.local.CampusDataChanges
import com.sh1roko.sdjupocket.data.local.EpaySessionStore
import com.sh1roko.sdjupocket.data.local.SettingsStore
import com.sh1roko.sdjupocket.data.local.WidgetOption
import com.sh1roko.sdjupocket.di.ServiceLocator
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleSnapshot
import java.time.ZonedDateTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal fun widgetPrivacy(locked: Boolean, loggedIn: Boolean, current: Boolean): String? = when {
    locked -> "应用已加锁"
    !loggedIn -> "请先登录校园账号"
    !current -> "数据已更改"
    else -> null
}

/** Schedule widgets consume course data even when the full timetable screen is hidden. */
private val WidgetKind.sourceModule: Builtin
    get() = if (this == WidgetKind.Power) Builtin.Electricity else Builtin.ScheduleData

internal fun ModuleSnapshot.supportedWidgets() = WidgetKind.entries.filter { supported(it.sourceModule) }

internal fun WidgetKind.disabledMessage(snapshot: ModuleSnapshot): String? = when {
    !snapshot.supported(sourceModule) -> if (this == WidgetKind.Power) "本校未提供宿舍用电" else "本校未提供课表"
    snapshot.enabled(sourceModule) -> null
    this == WidgetKind.Power -> "宿舍用电已停用"
    else -> "课程服务已停用"
}

class NextLessonWidget : CampusWidget()
class TodayWidget : CampusWidget()
class WeekWidget : CampusWidget()
class PowerWidget : CampusWidget()

abstract class CampusWidget : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        WidgetUpdates.request(context, goAsync())
    }
}

class WidgetClock : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_TICK, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED ->
                WidgetUpdates.request(context, goAsync())
        }
    }

    internal companion object {
        const val ACTION_TICK = "com.sh1roko.sdjupocket.WIDGET_TICK"
    }
}

/** Never run a remote query from the launcher. One snapshot serves all installed sizes. */
internal object WidgetUpdates {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()

    fun observe(context: Context) {
        scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            CampusDataChanges.events.collect {
                delay(150)
                update(context)
            }
        }
        // Reconcile launcher content if the previous process died after persisting a toggle.
        scope.launch { update(context) }
    }

    fun request(context: Context, result: BroadcastReceiver.PendingResult) {
        val app = context.applicationContext
        scope.launch {
            try {
                update(app)
            } finally {
                result.finish()
            }
        }
    }

    private suspend fun update(context: Context) {
        try {
            mutex.withLock { render(context) }
        } catch (e: Exception) {
            Log.w("CampusWidgets", "Update failed: " + e.javaClass.simpleName)
        }
    }

    private suspend fun render(context: Context) {
        val manager = context.getSystemService(AppWidgetManager::class.java) ?: return
        val widgets = WidgetKind.entries.associateWith { kind ->
            manager.getAppWidgetIds(ComponentName(context, kind.provider))
        }.filterValues { it.isNotEmpty() }
        if (widgets.isEmpty()) {
            schedule(context, null)
            return
        }
        val settings = SettingsStore.get(context)
        val appearance = settings.current.widgets
        val modules = ServiceLocator.modules
        val snapshot = modules.current
        val school = ServiceLocator.schoolChanges.value
        // A school change queues a new render. Never pair another school's data with this snapshot.
        if (snapshot.services.school != school.source.id || !school.current()) return
        val active = widgets.keys.filter { it.disabledMessage(snapshot) == null }
        val session = ServiceLocator.sessionStore
        val owner = session.loginName
        val generation = session.generation
        val rooms = if (WidgetKind.Power in active) EpaySessionStore(context, session) { ServiceLocator.appDatabase } else null
        val room = rooms?.readRoomNo().orEmpty()
        val clock = ZonedDateTime.now(ServiceLocator.schoolCalendar.zone)
        val now = clock.toLocalDateTime()
        fun privacyMessage() = widgetPrivacy(
            settings.isPinEnabled, session.isLoggedIn && owner.isNotBlank(),
            generation == session.generation && owner == session.loginName && room == rooms?.roomNo.orEmpty() &&
                modules.current === snapshot && school.current(),
        )
        val data = privacyMessage()?.let { WidgetData(hidden = it) } ?: runCatching {
            if (active.isEmpty()) return@runCatching WidgetData()
            val agenda = if (active.any { it != WidgetKind.Power } && modules.current === snapshot) runCatching {
                val date = now.toLocalDate()
                val wholeWeek = WidgetKind.Week in active
                val includeTomorrow = WidgetKind.Next in active && appearance[WidgetOption.Tomorrow]
                val host = ServiceLocator.schedule
                school.check()
                val window = if (wholeWeek) host.localWeek(date, includeTomorrow)
                    else host.localWindow(date, includeTomorrow)
                WidgetAgenda.from(window, now, wholeWeek, includeTomorrow)
            }.getOrNull() else null
            val power = if (WidgetKind.Power in active && room.isNotBlank() && school.current() &&
                modules.current === snapshot) runCatching {
                val date = now.toLocalDate()
                ServiceLocator.electricity.read {
                    WidgetPower.from(latest(room, date), recent(room, date), date)
                }
            }.getOrNull() else null
            WidgetData(agenda, power, room.isNotBlank())
        }.getOrElse { WidgetData(hidden = "点击重新加载") }

        for ((kind, ids) in widgets) for (id in ids) {
            val options = manager.getAppWidgetOptions(id)
            val landscape = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
            val height = options.getInt(if (landscape) AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT
                else AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 140)
            val width = options.getInt(if (landscape) AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH
                else AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, WEEK_MIN_DP)
            val hidden = privacyMessage() ?: kind.disabledMessage(snapshot)
                ?: if (kind == WidgetKind.Power && data.hidden == null && data.power == null &&
                    !snapshot.enabled(Builtin.ElectricityView)) "点按前往内置组件" else null
            fun build(content: WidgetData) = kind.build(context, content, height, appearance, width = width)
            val views = build(hidden?.let { WidgetData(hidden = it) } ?: data)
            runCatching {
                synchronized(session) {
                    val reason = privacyMessage()
                    val safe = if (reason == null || reason == hidden) views else
                        build(WidgetData(hidden = reason))
                    // A switch always queues a fresh render. Never publish from the previous activation.
                    modules.withSnapshot {
                        if (it === snapshot && school.current()) school.commit { manager.updateAppWidget(id, safe) }
                    }
                }
            }
                .onFailure { Log.w("CampusWidgets", "Render failed: " + it.javaClass.simpleName) }
        }
        val boundary = data.agenda?.nextChange() ?: data.power?.let { now.toLocalDate().plusDays(1).atStartOfDay() }
        val next = boundary?.takeIf { privacyMessage() == null }?.let {
            ZonedDateTime.ofLocal(it, clock.zone, clock.offset).toInstant().toEpochMilli()
        }
        modules.withSnapshot {
            if (it === snapshot && school.current()) school.commit { schedule(context, next) }
        }
    }

    /** Non-wakeup alarm. A delayed alarm recalculates from the current clock on delivery. */
    private fun schedule(context: Context, boundary: Long?) {
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return
        val intent = Intent(context, WidgetClock::class.java).setAction(WidgetClock.ACTION_TICK)
        val flags = if (boundary == null) PendingIntent.FLAG_NO_CREATE else PendingIntent.FLAG_UPDATE_CURRENT
        val tick = PendingIntent.getBroadcast(context, 0, intent, flags or PendingIntent.FLAG_IMMUTABLE) ?: return
        if (boundary == null) alarms.cancel(tick)
        else alarms.set(AlarmManager.RTC, boundary, tick)
    }
}
