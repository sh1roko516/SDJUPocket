package com.sh1roko.sdjupocket

import android.content.Intent
import android.os.Bundle
import android.view.ViewTreeObserver
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import com.sh1roko.sdjupocket.automation.OPEN_REMINDER
import com.sh1roko.sdjupocket.data.local.SettingsStore
import com.sh1roko.sdjupocket.di.ServiceLocator
import com.sh1roko.sdjupocket.ui.component.AppLockGate
import com.sh1roko.sdjupocket.ui.component.ScreenshotHost
import com.sh1roko.sdjupocket.ui.screen.MainScreen
import com.sh1roko.sdjupocket.ui.theme.LocalIsDarkTheme
import com.sh1roko.sdjupocket.ui.theme.SdjupocketTheme
import com.sh1roko.sdjupocket.widget.WidgetKind
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 应用唯一 Activity。
 */
class MainActivity : ComponentActivity() {
    private val entryRequest = mutableStateOf<PendingEntry?>(null)

    private var notificationsAllowed: Boolean? = null

    override fun onResume() {
        super.onResume()
        val allowed = com.sh1roko.sdjupocket.automation.ReminderCoordinator.notificationsAllowed(this)
        if (notificationsAllowed != allowed) {
            notificationsAllowed = allowed
            com.sh1roko.sdjupocket.data.local.CampusDataChanges.notifyChanged()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receiveEntry(intent)
    }

    private fun receiveEntry(intent: Intent) {
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        if (intent.action != WidgetKind.ACTION_OPEN && intent.action != OPEN_REMINDER) {
            entryRequest.value = null
            return
        }
        val zone = ServiceLocator.schoolCalendar.zone
        val today = LocalDate.now(zone)
        val target = when (intent.action) {
            WidgetKind.ACTION_OPEN -> widgetEntryTarget(
                intent.getStringExtra(WidgetKind.EXTRA_KIND),
                intent.getStringExtra(WidgetKind.EXTRA_TARGET_DATE),
                today,
            )
            OPEN_REMINDER -> reminderEntryTarget(intent.getStringExtra("kind"), intent.getLongExtra("at", 0L), today, zone)
            else -> null
        }
        entryRequest.value = PendingEntry.received(target, today)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        entryRequest.value?.let { pending ->
            outState.putString(ENTRY_TARGET, pending.target.name)
            outState.putString(ENTRY_DATE, pending.date?.toString())
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val settings = lifecycleScope.async(Dispatchers.IO) { SettingsStore.get(applicationContext) }
        val wallpaper = lifecycleScope.launch(Dispatchers.IO) {
            val store = settings.await()
            try {
                store.wallpaper.load()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: OutOfMemoryError) {
                // An optional bitmap may be too large for a low-memory device.
            } catch (_: Exception) {
                // A missing or unreadable wallpaper leaves the default theme in place.
            }
        }
        if (savedInstanceState == null) {
            receiveEntry(intent)
        } else {
            // The launch intent can already have been consumed or replaced by onNewIntent.
            entryRequest.value = PendingEntry.restored(
                savedInstanceState.getString(ENTRY_TARGET), savedInstanceState.getString(ENTRY_DATE),
            )
        }
        enableEdgeToEdge()
        val legacySplash = LaunchMotion.install(this)
        // On Android 12+ the system draws the animated icon during first-frame preparation.
        val decor = window.decorView
        val hold = ViewTreeObserver.OnPreDrawListener { false }
        if (legacySplash == null) decor.viewTreeObserver.addOnPreDrawListener(hold)
        lifecycleScope.launch {
            try {
                legacySplash?.let { withTimeoutOrNull(FIRST_FRAME_WAIT_MS) { it.awaitFirstFrame() } }
                // Settings (including the lock policy) are required. Never force the first
                // composition to wait on the singleton's initialization lock on the UI thread.
                settings.await()
                // Compose once with the decoded wallpaper and its seed. A slow decode may
                // finish after this deadline and update the existing theme through StateFlow.
                withTimeoutOrNull(WALLPAPER_WAIT_MS) { wallpaper.join() }
            } finally {
                if (legacySplash == null) decor.viewTreeObserver.removeOnPreDrawListener(hold)
            }
            showContent()
            legacySplash?.contentReady()
        }
    }

    private companion object {
        const val FIRST_FRAME_WAIT_MS = 800L
        const val WALLPAPER_WAIT_MS = 1_200L
        const val ENTRY_TARGET = "sdjupocket.pending.target"
        const val ENTRY_DATE = "sdjupocket.pending.date"
    }

    private fun showContent() {
        setContent {
            SdjupocketTheme {
                val dark = LocalIsDarkTheme.current
                LaunchedEffect(dark) {
                    // Apply the window background after attachment, as in MiuixPredictiveBack.
                    // On Flyme the initial window alone can yield just start/end callbacks.
                    window.setBackgroundDrawableResource(if (dark) android.R.color.black else android.R.color.white)
                    val insets = WindowCompat.getInsetsController(window, window.decorView)
                    insets.isAppearanceLightStatusBars = !dark
                    insets.isAppearanceLightNavigationBars = !dark
                }
                // 启动解锁：开启 PIN / 生物识别后先验证再进主界面
                AppLockGate {
                    ScreenshotHost(this@MainActivity) {
                        val pending = entryRequest.value
                        MainScreen(
                            recovery = intent.action == "com.sh1roko.sdjupocket.action.RECOVERY",
                            entryRequest = pending?.target,
                            entryDate = pending?.date,
                            onEntryHandled = { if (entryRequest.value == pending) entryRequest.value = null },
                        )
                    }
                }
            }
        }
    }
}

internal enum class EntryTarget { Schedule, Tomorrow, Homework, Power }

/** Re-evaluate stale desktop shortcuts against today's campus date when opened. */
internal fun widgetEntryTarget(kind: String?, date: String?, today: LocalDate): EntryTarget? = when (kind) {
    WidgetKind.Power.name -> EntryTarget.Power
    WidgetKind.Next.name -> if (date == today.plusDays(1).toString()) EntryTarget.Tomorrow else EntryTarget.Schedule
    else -> EntryTarget.Schedule.takeIf { WidgetKind.entries.any { it.name == kind } }
}
