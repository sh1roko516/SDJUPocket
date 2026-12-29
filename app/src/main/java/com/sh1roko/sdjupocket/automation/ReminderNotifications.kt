package com.sh1roko.sdjupocket.automation

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.service.notification.StatusBarNotification
import com.sh1roko.sdjupocket.MainActivity
import com.sh1roko.sdjupocket.R
import com.sh1roko.sdjupocket.data.local.CampusDataChanges
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal const val OPEN_REMINDER = "com.sh1roko.sdjupocket.action.OPEN_REMINDER"
private const val FLAGS = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
private const val TICK = "com.sh1roko.sdjupocket.action.CHECK_REMINDERS"
private const val TAG = "local-event/"

internal fun isCurrentLowReading(reading: PowerReading, rule: ReminderRule, now: Long): Boolean =
    reading.measuredAt in 1L..now && now - reading.measuredAt < 48 * 60 * 60_000L &&
        reading.value >= 0 && reading.value < rule.threshold

// A visible notification can outlive a destination. MainScreen resolves the target at tap time.
internal val ReminderKind.notificationText: String
    get() = when (this) {
        ReminderKind.COURSE -> "有课即将开始，点此查看"
        ReminderKind.HOMEWORK -> "有作业将在 24 小时内截止，点此查看"
        ReminderKind.ELECTRICITY -> "宿舍电量已低于设定值，点此查看"
    }

internal class ReminderNotifications(private val app: Context) {
    private val manager = app.getSystemService(NotificationManager::class.java)

    fun schedule(at: Long?) {
        val alarms = app.getSystemService(AlarmManager::class.java) ?: return
        val tick = PendingIntent.getBroadcast(
            app, 0, Intent(app, ReminderWake::class.java).setAction(TICK),
            if (at == null) PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE else FLAGS,
        ) ?: return
        if (at == null) alarms.cancel(tick)
        else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, tick)
    }

    fun inbox(): List<StatusBarNotification> = manager?.activeNotifications.orEmpty()
        .filter { it.tag?.startsWith(TAG) == true && it.notification.channelId == ReminderCoordinator.CHANNEL }

    fun clear() = cancel(inbox())

    fun cancel(entries: List<StatusBarNotification>) = entries.forEach { manager?.cancel(it.tag, it.id) }

    fun obsolete(
        posted: List<StatusBarNotification>, owner: String, active: Set<ReminderKind>,
        inputs: ReminderInputs, settings: ReminderSettings, now: Long,
    ): List<StatusBarNotification> {
        fun tokens(items: List<ReminderItem>?) = items.orEmpty().asSequence()
            .filter { it.eligible && it.at > now }
            .map { reminderDigest(it.id, it.at.toString()) }.toSet()
        val course by lazy { tokens(inputs.courses) }
        val homework by lazy { tokens(inputs.homework) }
        return posted.filterNot { entry ->
            val kind = ReminderKind.entries.getOrNull(entry.id)
            val scope = entry.notification.extras.getString("scope")
            kind != null && kind in active && entry.tag?.startsWith("$TAG$owner/") == true &&
                when (kind) {
                    ReminderKind.ELECTRICITY -> inputs.power?.let {
                        isCurrentLowReading(it, settings.rule(kind), now) &&
                            entry.notification.extras.getString("scope") == reminderDigest(it.sourceId)
                    } == true
                    ReminderKind.COURSE -> scope in course
                    ReminderKind.HOMEWORK -> scope in homework
                }
        }
    }

    private var channelReady = false

    fun send(action: ReminderAction, now: Long, inputs: ReminderInputs, zone: ZoneId): Boolean {
        val service = manager ?: return false
        if (Build.VERSION.SDK_INT >= 33 && app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED) return false
        if (!ReminderCoordinator.notificationsAllowed(app)) return false
        val item = action.item
        val scope = if (item == null) reminderDigest(inputs.power?.sourceId ?: return false)
            else reminderDigest(item.id, item.at.toString())
        val ttl = item?.let { it.at - now } ?: 6 * 60 * 60_000L
        if (ttl <= 0) return false
        return try {
            if (!channelReady) {
                service.createNotificationChannel(NotificationChannel(
                    ReminderCoordinator.CHANNEL, "本地提醒", NotificationManager.IMPORTANCE_DEFAULT,
                ).apply { lockscreenVisibility = Notification.VISIBILITY_SECRET })
                channelReady = true
            }
            val intent = Intent(app, MainActivity::class.java).setAction(OPEN_REMINDER)
                .putExtra("kind", action.kind.name)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            val request = if (action.kind == ReminderKind.COURSE && item != null) {
                intent.putExtra("at", item.at)
                1000 + java.time.Instant.ofEpochMilli(item.at).atZone(zone).dayOfYear
            } else 500 + action.kind.ordinal
            val target = PendingIntent.getActivity(app, request, intent, FLAGS)
            val slot = action.kind.ordinal
            val notification = Notification.Builder(app, ReminderCoordinator.CHANNEL)
                .setSmallIcon(R.drawable.widget_ic_date).setContentTitle("口袋电机")
                .setContentText(action.kind.notificationText).setContentIntent(target)
                .setVisibility(Notification.VISIBILITY_SECRET)
                .setOnlyAlertOnce(true).setAutoCancel(true).setTimeoutAfter(ttl)
                .setCategory(Notification.CATEGORY_REMINDER)
                .setExtras(android.os.Bundle().apply { putString("scope", scope) })
                .build()
            service.notify("$TAG${action.event.ownerScope}/${action.token}", slot, notification)
            true
        } catch (_: RuntimeException) {
            false
        }
    }
}

/** Wake-ups only trigger re-evaluation. They contain no event, credential or authority to notify. */
class ReminderWake : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            TICK, Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_MY_PACKAGE_REPLACED -> Unit
            else -> return
        }
        val pending = goAsync()
        scope.launch {
            try {
                withTimeoutOrNull(8_000) { checkNow(context.applicationContext) }
            } finally {
                pending.finish()
            }
        }
    }

    internal companion object {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        fun observe(app: Context) {
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                CampusDataChanges.events.collect {
                    delay(120)
                    checkNow(app)
                }
            }
            scope.launch { checkNow(app) }
        }

        private suspend fun checkNow(app: Context) {
            try {
                ReminderCoordinator.dispatch(app)
            } catch (cancelled: CancellationException) {
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
            } catch (_: Exception) {
                // Fail closed. A later committed change or explicit check retries from local data.
            }
        }
    }
}
