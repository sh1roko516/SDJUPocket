package com.sh1roko.sdjupocket.dev

import android.app.NotificationManager
import android.content.Context
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout

/** Opt in on a test emulator only. Uses fictitious events, no school account or clock changes. */
internal suspend fun verifyLocalNotices(context: Context) {
    check(BackgroundSubscriptions.allowed(context))
    val manager = requireNotNull(context.getSystemService(NotificationManager::class.java))
    val grant = SurfaceGrant("1".repeat(64), "2".repeat(64), 10)
    val now = System.currentTimeMillis()
    val events = listOf(
        ReminderEvent("example-1", now + 300_000, "示例课程", "08:30"),
        ReminderEvent("example-2", now + 300_000, "示例实验", null),
        ReminderEvent("example-3", now + 360_000, "示例讲座", null),
    )
    val initial = planReminders(events, 10, now, emptyMap())
    fun notices() = manager.activeNotifications.filter { it.tag?.startsWith(grant.ticket + ":") == true }
    suspend fun waitFor(count: Int) = withTimeout(3_000) {
        while (notices().size != count) delay(50)
    }
    fun post(active: List<ReminderEvent>, plan: ReminderPlan) =
        BackgroundSubscriptions.postEvents(context, grant, "本地测试", active, plan, now)
    try {
        post(events, initial)
        waitFor(2)
        val dismissed = notices().first()
        manager.cancel(dismissed.tag, dismissed.id)
        waitFor(1)
        val next = planReminders(events, 10, now, initial.sent)
        post(events, next)
        delay(350)
        check(notices().single().tag != dismissed.tag)
        post(emptyList(), planReminders(emptyList(), 10, now, next.sent))
        waitFor(0)
    } finally {
        notices().forEach { manager.cancel(it.tag, it.id) }
    }
}
