package com.sh1roko.sdjupocket.dev

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import kotlinx.coroutines.*

private const val JOB = 4901
private const val NOTICE = 4902
private const val CHANNEL = "plugin-events"
private const val WAKE = "com.sh1roko.sdjupocket.dev.SUBSCRIPTIONS"
internal const val OPEN_SURFACE = "com.sh1roko.sdjupocket.dev.OPEN_SURFACE"
internal const val HANDLE = "handle"
private const val HOUR = 3_600_000L

// Widget callbacks and alarms enqueue a single replaceable job. No plugin can select an
// Android action, decide when to wake the device, or ask for exact alarm access.
internal object BackgroundSubscriptions {
    fun request(context: Context) {
        val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
        val job = JobInfo.Builder(JOB, ComponentName(context, SubscriptionJob::class.java))
            .setMinimumLatency(100).setOverrideDeadline(1500).build()
        val scheduled = try {
            scheduler.schedule(job) == JobScheduler.RESULT_SUCCESS
        } catch (_: IllegalStateException) {
            false
        }
        if (!scheduled) alarm(context, System.currentTimeMillis() + 60_000L, false)
    }

    fun allowed(context: Context): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        return (Build.VERSION.SDK_INT < 33 ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
            manager.areNotificationsEnabled() && manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    private fun open(context: Context, grant: SurfaceGrant?): PendingIntent {
        val intent = Intent(context, ShellActivity::class.java)
        if (grant != null) intent.setAction(OPEN_SURFACE).putExtra(HANDLE, grant.ticket)
            // Extras alone do not distinguish PendingIntents.
            .setData(android.net.Uri.fromParts("sdjupocket-surface", grant.ticket, null))
        return PendingIntent.getActivity(context, JOB, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun alarm(context: Context, at: Long?, wake: Boolean) {
        val manager = context.getSystemService(AlarmManager::class.java) ?: return
        val flags = if (at == null) PendingIntent.FLAG_NO_CREATE else PendingIntent.FLAG_UPDATE_CURRENT
        val token = PendingIntent.getBroadcast(context, if (wake) NOTICE else JOB,
            Intent(context, SubscriptionReceiver::class.java).setAction(WAKE),
            flags or PendingIntent.FLAG_IMMUTABLE) ?: return
        if (at == null) manager.cancel(token)
        else if (wake) manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, token)
        else manager.set(AlarmManager.RTC, at, token)
    }

    // Called on IO after a shelf edit. Remove old private data even if a background job is delayed.
    fun changed(context: Context, shelf: ExtensionShelf, previous: SurfaceBindings?) {
        val active = ExtensionShelf.withShelfLock {
            val bindings = shelf.load().surfaces
            if (previous == null || previous != bindings) {
                clean(context, bindings)
                if (bindings.widget != null && previous != null && bindings.widget != previous.widget &&
                    SubscriptionWidget.placed(context)) {
                    SubscriptionWidget.render(context, null, open(context, bindings.widget), true)
                }
            }
            !bindings.empty
        }
        if (active) request(context)
    }

    private fun clean(context: Context, bindings: SurfaceBindings) {
        if (bindings.widget == null && SubscriptionWidget.placed(context)) {
            SubscriptionWidget.render(context, null, open(context, null), false)
        }
        val manager = context.getSystemService(NotificationManager::class.java)
        val keep = bindings.reminders.values.map { it.ticket }.toSet()
        manager?.activeNotifications?.filter { it.id == NOTICE && it.tag?.substringBefore(':') !in keep }?.forEach {
            manager.cancel(it.tag, NOTICE)
        }
        receipts(context).prune(bindings)
        if (bindings.reminders.isEmpty()) alarm(context, null, true)
        if (bindings.empty) alarm(context, null, false)
    }

    private fun receipts(context: Context) = ReminderReceipts(File(context.noBackupFilesDir, "extensions-v1"))

    suspend fun update(context: Context) {
        val shelf = devShelf(context)
        val inventory = shelf.load()
        val bindings = inventory.surfaces
        val epoch = servicePublications.value
        val sources = ExtensionShelf.campusChanges.value
        val runtime = ServiceRuntime(shelf) { input, depth, exchange ->
            ComputeRunner.run(context, input, depth = depth, exchange = exchange)
        }
        val placed = SubscriptionWidget.placed(context)
        val widget = bindings.widget?.takeIf { placed }
        val visible = allowed(context)
        val events = mutableMapOf<SurfaceGrant, List<ReminderEvent>>()
        fun owner(grant: SurfaceGrant) = inventory.entries.single { it.digest == grant.owner }
        // Get reminders first. Every evaluation uses a fresh read-only transaction.
        for (grant in bindings.reminders.values) {
            if (!visible) break
            val reading = runtime.read(ServiceSubscription.Reminders(owner(grant), inventory.revision))
            if (reading is Reading.Ready) events[grant] = reading.value
        }
        val card = widget?.let {
            val reading = runtime.read(ServiceSubscription.Widget(owner(it), inventory.revision))
            (reading as? Reading.Ready)?.value
        }
        val job = currentCoroutineContext().job
        ExtensionShelf.withShelfLock {
            job.ensureActive()
            val current = shelf.load()
            if (inventory.revision != current.revision || bindings != current.surfaces ||
                servicePublications.value != epoch || ExtensionShelf.campusChanges.value != sources) {
                clean(context, current.surfaces)
                request(context)
                return@withShelfLock
            }
            clean(context, bindings)
            val now = System.currentTimeMillis()
            var wake: Long? = null
            var check = Long.MAX_VALUE
            if (widget != null || bindings.reminders.isNotEmpty()) {
                if (current.school.sessionId != null && current.school.expiresAt > now) check = current.school.expiresAt
                if (widget != null) check = minOf(check, now + HOUR - now % HOUR)
            }
            if (bindings.reminders.isNotEmpty() && visible && allowed(context)) {
                // Refresh the rolling event window even on quiet days. A failed local read
                // gets a bounded retry. No stored event body is used as a fallback.
                wake = now + 12 * HOUR
                val ledger = receipts(context)
                for (grant in bindings.reminders.values) {
                    val items = events[grant]
                    if (items == null) {
                        cancelOld(context, grant, emptySet())
                        check = minOf(check, now + 15 * 60_000L)
                        continue
                    }
                    val plan = try {
                        val sent = ledger.read(grant)
                        val planned = planReminders(items, grant.lead, now, sent)
                        if (planned.sent != sent) ledger.save(grant, planned.sent)
                        try {
                            postEvents(context, grant, owner(grant).spec.name, items, planned, now)
                        } catch (error: RuntimeException) {
                            ledger.save(grant, sent)
                            throw error
                        }
                        planned
                    } catch (_: java.io.IOException) {
                        check = minOf(check, now + 15 * 60_000L)
                        continue
                    } catch (_: SecurityException) {
                        continue
                    }
                    plan.next?.let { wake = minOf(wake ?: it, it) }
                    // Ten rows may be a truncated projection. Re-evaluate after the first ends.
                    if (items.size == 10) items.firstOrNull { it.at > now }?.let {
                        wake = minOf(wake ?: it.at, it.at)
                    }
                }
            }
            // An earlier non-waking widget tick must never mask a reminder when the device sleeps.
            alarm(context, wake, true)
            alarm(context, check.takeUnless { it == Long.MAX_VALUE }, false)
            if (widget != null) SubscriptionWidget.render(context, card, open(context, widget), card == null)
        }
    }

    private fun cancelOld(context: Context, grant: SurfaceGrant, keep: Set<String>): Set<String> {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return emptySet()
        val displayed = manager.activeNotifications.filter {
            it.id == NOTICE && it.tag?.startsWith(grant.ticket + ":") == true
        }.mapNotNull { it.tag }.toSet()
        (displayed - keep).forEach { manager.cancel(it, NOTICE) }
        return displayed
    }

    internal fun postEvents(
        context: Context, grant: SurfaceGrant, plugin: String, events: List<ReminderEvent>,
        plan: ReminderPlan, now: Long,
    ) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        // Simultaneous events share one notice. Different start times expire independently.
        val groups = events.filter { it.at > now && it.at - now <= grant.lead * 60_000L }
            .groupBy { grant.ticket + ":" + it.at }
        val displayed = cancelOld(context, grant, groups.keys)
        for ((tag, active) in groups) {
            val fresh = active.any { it in plan.due }
            if (!fresh && tag !in displayed) continue // Do not resurrect a dismissed notice.
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "插件提醒", NotificationManager.IMPORTANCE_DEFAULT)
                .apply { lockscreenVisibility = Notification.VISIBILITY_SECRET })
            val shown = if (tag in displayed) active else active.filter { it in plan.due }
            val lines = shown.map { listOfNotNull(it.title, it.detail).joinToString(" · ") }
            val style = Notification.InboxStyle()
            lines.forEach { style.addLine(it) }
            val timeout = active.first().at - System.currentTimeMillis()
            if (timeout <= 0) continue
            val notice = Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle("$plugin · 即将开始")
                .setContentText(lines.first())
                .setStyle(style)
                .setOnlyAlertOnce(!fresh)
                .setCategory(Notification.CATEGORY_REMINDER)
                .setVisibility(Notification.VISIBILITY_SECRET)
                .setContentIntent(open(context, grant))
                .setTimeoutAfter(timeout)
                .setAutoCancel(true)
                .build()
            if (Build.VERSION.SDK_INT >= 33 &&
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                throw SecurityException()
            }
            manager.notify(tag, NOTICE, notice)
        }
    }
}

class SubscriptionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            WAKE, Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED, Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED -> BackgroundSubscriptions.request(context)
        }
    }
}

class SubscriptionJob : JobService() {
    private var task: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        task = CoroutineScope(Dispatchers.Main.immediate).launch {
            val retry = try {
                withContext(Dispatchers.IO) { BackgroundSubscriptions.update(applicationContext) }
                false
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                true
            }
            ensureActive()
            jobFinished(params, retry)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        task?.cancel()
        return true
    }
}
