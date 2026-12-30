package com.sh1roko.sdjupocket.dev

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
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

private const val CHECK = "com.sh1roko.sdjupocket.dev.CHECK_CHAOXING"
internal const val CHAOXING_REMINDER_OPEN = "com.sh1roko.sdjupocket.dev.OPEN_CHAOXING"
private const val TAP = "chaoxingTap"
private const val CHANNEL = "chaoxing-homework"
private const val NOTICE = 42

private fun store(context: Context) = ChaoxingReminderStore(File(context.noBackupFilesDir, "extensions-v1"))

/** Changes and delivery run on IO, using the same lock as plugin and account revocation. */
internal object ChaoxingReminders {
    private val current = MutableStateFlow<ChaoxingReminderScope?>(null)
    val active = current.asStateFlow()

    fun allowed(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED) return false
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        return manager.channelEnabled()
    }

    private fun NotificationManager.channelEnabled() = areNotificationsEnabled() &&
        getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE

    fun change(
        context: Context, shelf: ExtensionShelf, reviewed: Inventory, entry: Entry,
        previous: ChaoxingReminderScope?, enable: Boolean,
    ): Boolean = ExtensionShelf.withChaoxingReminderLock {
        try {
            val scope = requireNotNull(reviewed.chaoxingReminderScope(entry))
            val inventory = shelf.load()
            require(inventory.revision == reviewed.revision && inventory.chaoxingReminderScope(entry) == scope)
            val files = store(context)
            val old = files.read()?.takeIf { it.owner == scope.owner }
            require(old?.scope == previous && (enable || previous == scope))
            if (enable) {
                require(allowed(context))
                require(shelf.snapshot(entry).learning != null)
                val state = old?.disabled() ?: ChaoxingReminderState(scope.owner)
                files.save(state.copy(scope = scope))
            } else files.forget(scope.reader)
            current.value = if (enable) scope else null
            dismiss(context)
            current.value = dispatch(context, shelf)
            current.value == (if (enable) scope else null)
        } catch (_: Exception) {
            false
        }
    }

    fun refresh(context: Context, shelf: ExtensionShelf? = null) {
        ExtensionShelf.withChaoxingReminderLock {
            try {
                current.value = dispatch(context, shelf)
            } catch (_: Exception) {
                // A later launch or inventory change retries from disk. Never reuse a cached feed.
                runCatching { dismiss(context) }
            }
        }
    }

    private fun dispatch(context: Context, provided: ExtensionShelf?): ChaoxingReminderScope? {
        val files = store(context)
        val state = files.read()
        if (state?.scope == null) {
            dismiss(context)
            return null
        }
        // A boot or clock-change broadcast with no opt-in never opens an account or inventory.
        val shelf = provided ?: devShelf(context)
        val inventory = shelf.load()
        val entry = state.destination(inventory)
        if (entry == null || !allowed(context)) {
            dismiss(context)
            if (inventory.learning.session?.encodeToByteArray()?.sha256() != state.owner) files.clear()
            else files.forget(state.scope.reader)
            return null
        }
        val snapshot = shelf.snapshot(entry)
        require(state.destination(snapshot.inventory) == entry && shelf.isCurrent(snapshot))
        val now = System.currentTimeMillis()
        val check = state.evaluate(requireNotNull(snapshot.learning), now)
        val updated = check.state
        // Persist receipts before handing the notification to another process.
        if (state != updated) files.save(updated)
        if (check.post) {
            try {
                post(context, updated)
            } catch (_: RuntimeException) {
                files.save(state)
                schedule(context, minOf(check.nextAt ?: Long.MAX_VALUE, now + 300_000L))
                return state.scope
            }
        } else if (updated.tap.isEmpty()) {
            context.getSystemService(NotificationManager::class.java)?.cancel(NOTICE)
        }
        schedule(context, check.nextAt)
        return state.scope
    }

    /** ShellActivity is exported. An action, an ID or a stale tap alone cannot launch a reader. */
    fun consume(context: Context, intent: Intent, shelf: ExtensionShelf, inventory: Inventory): Entry? {
        if (intent.action != CHAOXING_REMINDER_OPEN) return null
        return ExtensionShelf.withChaoxingReminderLock {
            try {
                val files = store(context)
                val state = requireNotNull(files.read())
                val tap = intent.getStringExtra(TAP)
                require(state.accepts(tap, System.currentTimeMillis()))
                require(inventory.revision == ExtensionShelf.revisions.value && allowed(context))
                val entry = requireNotNull(state.destination(inventory))
                // A rejected sign-in can pause the feed without advancing the inventory revision.
                val snapshot = shelf.snapshot(entry)
                require(shelf.isCurrent(snapshot) && state.destination(snapshot.inventory) == entry)
                require(state.accepts(tap, System.currentTimeMillis(), requireNotNull(snapshot.learning)))
                files.save(state.copy(tap = "", until = 0))
                entry
            } catch (_: Exception) {
                null
            }
        }
    }

    private fun post(context: Context, state: ChaoxingReminderState) {
        val manager = requireNotNull(context.getSystemService(NotificationManager::class.java))
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "学习通作业", NotificationManager.IMPORTANCE_DEFAULT)
            .apply { lockscreenVisibility = Notification.VISIBILITY_SECRET })
        val target = PendingIntent.getActivity(context, NOTICE,
            Intent(context, ShellActivity::class.java).setAction(CHAOXING_REMINDER_OPEN).putExtra(TAP, state.tap),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_CANCEL_CURRENT)
        val now = System.currentTimeMillis()
        check(now >= state.checkedAt && now < state.until && manager.channelEnabled())
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED) throw SecurityException()
        manager.notify(NOTICE, Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(context.getString(R.string.app_name))
            .setContentText("有作业将在 24 小时内截止，点此查看")
            .setVisibility(Notification.VISIBILITY_SECRET)
            .setCategory(Notification.CATEGORY_REMINDER)
            .setContentIntent(target)
            .setTimeoutAfter(state.until - now)
            .setAutoCancel(true)
            .build())
    }

    private fun dismiss(context: Context) {
        context.getSystemService(NotificationManager::class.java)?.cancel(NOTICE)
        schedule(context, null)
    }

    private fun schedule(context: Context, at: Long?) {
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return
        val flags = if (at == null) PendingIntent.FLAG_NO_CREATE else PendingIntent.FLAG_UPDATE_CURRENT
        val wake = PendingIntent.getBroadcast(context, NOTICE,
            Intent(context, ChaoxingReminderReceiver::class.java).setAction(CHECK),
            flags or PendingIntent.FLAG_IMMUTABLE) ?: return
        if (at == null) alarms.cancel(wake)
        else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, wake)
    }
}

/** Private, explicit wake-ups contain no data. Boot and replacement restore the next inexact alarm. */
class ChaoxingReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            CHECK, Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_TIME_CHANGED, Intent.ACTION_MY_PACKAGE_REPLACED -> Unit
            else -> return
        }
        val pending = goAsync()
        val app = context.applicationContext
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                ChaoxingReminders.refresh(app)
            } finally {
                pending.finish()
            }
        }
    }
}
