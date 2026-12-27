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
import com.sh1roko.sdjupocket.data.local.JwglCacheStore
import com.sh1roko.sdjupocket.data.local.SettingsStore
import com.sh1roko.sdjupocket.data.local.db.scheduleRules
import com.sh1roko.sdjupocket.data.model.AcademicTerm
import com.sh1roko.sdjupocket.data.model.ScheduleRules
import com.sh1roko.sdjupocket.data.remote.jwgl.ScheduleParser
import com.sh1roko.sdjupocket.di.ServiceLocator
import java.time.Instant
import java.time.LocalDateTime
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
        val manager = AppWidgetManager.getInstance(context)
        val widgets = WidgetKind.entries.associateWith { kind ->
            manager.getAppWidgetIds(ComponentName(context, kind.provider))
        }.filterValues { it.isNotEmpty() }
        if (widgets.isEmpty()) {
            schedule(context, null)
            return
        }
        val settings = SettingsStore.get(context)
        val session = ServiceLocator.sessionStore
        val owner = session.loginName
        val generation = session.generation
        val rooms = EpaySessionStore(context)
        val room = rooms.roomNo
        val now = LocalDateTime.now(campusZone)
        fun privacyMessage() = widgetPrivacy(
            settings.isPinEnabled, session.isLoggedIn && owner.isNotBlank(),
            generation == session.generation && owner == session.loginName && room == rooms.roomNo,
        )
        val data = privacyMessage()?.let { WidgetData(hidden = it) } ?: runCatching {
            val db = ServiceLocator.appDatabase
            val accountId = db.findAccount(owner)?.id
            val agenda = if (widgets.keys.any { it != WidgetKind.Power }) runCatching {
                // A launcher tick must never initialize authentication, start a migration or upsert an account.
                val term = AcademicTerm.current(now.toLocalDate())
                val raw = accountId?.let { db.loadCourseCache(it, term.key)?.payloadJson }
                    ?: JwglCacheStore(context).run {
                        val cachedTerm = AcademicTerm.current(Instant.ofEpochMilli(scheduleSavedAt).atZone(campusZone).toLocalDate())
                        scheduleRaw.takeIf { scheduleAccount == owner && cachedTerm == term && it.isNotBlank() }
                    }
                raw?.let { ScheduleParser.parse(it, term) }?.let {
                    val rules = ScheduleRules(accountId?.let { id -> db.scheduleRules(id) }.orEmpty(), it.semester)
                    WidgetAgenda.from(it, rules, now)
                }
            }.getOrNull() else null
            val power = if (WidgetKind.Power in widgets && accountId != null && room.isNotBlank()) runCatching {
                val date = now.toLocalDate()
                WidgetPower.from(
                    db.latestElecReading(accountId, room, date.toString()),
                    db.elecReadings(accountId, room, date.minusDays(1).toString(), date.toString()),
                    date,
                )
            }.getOrNull() else null
            WidgetData(agenda, power, room.isNotBlank())
        }.getOrElse { WidgetData(hidden = "点击重新加载") }

        val appearance = settings.current.widgets
        for ((kind, ids) in widgets) for (id in ids) {
            val options = manager.getAppWidgetOptions(id)
            val landscape = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
            val height = options.getInt(if (landscape) AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT
                else AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 140)
            val views = kind.build(context, data, height, appearance)
            runCatching {
                synchronized(session) {
                    val hidden = privacyMessage()
                    val safe = if (hidden == null) views else
                        kind.build(context, WidgetData(hidden = hidden), height, appearance)
                    manager.updateAppWidget(id, safe)
                }
            }
                .onFailure { Log.w("CampusWidgets", "Render failed: " + it.javaClass.simpleName) }
        }
        val boundary = data.agenda?.nextChange() ?: data.power?.let { now.toLocalDate().plusDays(1).atStartOfDay() }
        schedule(context, boundary.takeIf { privacyMessage() == null })
    }

    /** Non-wakeup alarm. A delayed alarm recalculates from the current clock on delivery. */
    private fun schedule(context: Context, boundary: LocalDateTime?) {
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return
        val intent = Intent(context, WidgetClock::class.java).setAction(WidgetClock.ACTION_TICK)
        val flags = if (boundary == null) PendingIntent.FLAG_NO_CREATE else PendingIntent.FLAG_UPDATE_CURRENT
        val tick = PendingIntent.getBroadcast(context, 0, intent, flags or PendingIntent.FLAG_IMMUTABLE) ?: return
        if (boundary == null) alarms.cancel(tick)
        else alarms.set(AlarmManager.RTC, boundary.atZone(campusZone).toInstant().toEpochMilli(), tick)
    }
}
