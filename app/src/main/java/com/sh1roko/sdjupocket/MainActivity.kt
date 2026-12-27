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
import com.sh1roko.sdjupocket.data.local.SettingsStore
import com.sh1roko.sdjupocket.ui.component.AppLockGate
import com.sh1roko.sdjupocket.ui.component.ScreenshotHost
import com.sh1roko.sdjupocket.ui.screen.MainScreen
import com.sh1roko.sdjupocket.ui.theme.LocalIsDarkTheme
import com.sh1roko.sdjupocket.ui.theme.SdjupocketTheme
import com.sh1roko.sdjupocket.widget.WidgetKind
import com.sh1roko.sdjupocket.automation.OPEN_REMINDER
import com.sh1roko.sdjupocket.automation.ReminderKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 应用唯一 Activity。
 */
class MainActivity : ComponentActivity() {
    private val entryRequest = mutableStateOf<EntryTarget?>(null)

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
        entryRequest.value = when (intent.action) {
            WidgetKind.ACTION_OPEN -> when (val name = intent.getStringExtra(WidgetKind.EXTRA_KIND)) {
                WidgetKind.Power.name -> EntryTarget.Power
                WidgetKind.Next.name -> {
                    val tomorrow = java.time.LocalDate.now(com.sh1roko.sdjupocket.data.model.campusTimeZone).plusDays(1)
                    if (intent.getStringExtra(WidgetKind.EXTRA_TARGET_DATE) == tomorrow.toString()) EntryTarget.Tomorrow
                    else EntryTarget.Schedule
                }
                else -> EntryTarget.Schedule.takeIf { WidgetKind.entries.any { it.name == name } }
            }
            OPEN_REMINDER -> when (intent.getStringExtra("kind")) {
                ReminderKind.COURSE.name -> {
                    val zone = com.sh1roko.sdjupocket.automation.ReminderEngine.DEFAULT_ZONE
                    val at = java.time.Instant.ofEpochMilli(intent.getLongExtra("at", 0))
                    val date = at.atZone(zone).toLocalDate()
                    if (date == java.time.LocalDate.now(zone).plusDays(1)) EntryTarget.Tomorrow else EntryTarget.Schedule
                }
                ReminderKind.HOMEWORK.name -> EntryTarget.Homework
                ReminderKind.ELECTRICITY.name -> EntryTarget.Power
                else -> null
            }
            else -> null
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) receiveEntry(intent)
        val settings = lifecycleScope.async(Dispatchers.IO) { SettingsStore.get(applicationContext) }
        val wallpaper = lifecycleScope.async(Dispatchers.IO) {
            val store = settings.await().wallpaper
            try {
                store.load()
                store.image.value != null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: OutOfMemoryError) {
                // The optional bitmap may be too large for a low-memory device.
                false
            } catch (_: Exception) {
                false
            }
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
                // Prepare navigation and the lock gate while decoding. Release the cover only
                // after Compose has applied the wallpaper and its matching accent together.
                settings.await()
                val themed = CompletableDeferred<Unit>()
                showContent { themed.complete(Unit) }
                withTimeoutOrNull(WALLPAPER_WAIT_MS) {
                    if (wallpaper.await()) themed.await()
                }
            } finally {
                if (legacySplash == null) decor.viewTreeObserver.removeOnPreDrawListener(hold)
                else legacySplash.contentReady()
                decor.postInvalidateOnAnimation()
            }
        }
    }

    private companion object {
        const val FIRST_FRAME_WAIT_MS = 800L
        const val WALLPAPER_WAIT_MS = 1_200L
    }

    private fun showContent(onWallpaperApplied: () -> Unit) {
        setContent {
            SdjupocketTheme(onWallpaperApplied = onWallpaperApplied) {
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
                        MainScreen(
                            recovery = intent.action == "com.sh1roko.sdjupocket.action.RECOVERY",
                            entryRequest = entryRequest.value,
                            onEntryHandled = { entryRequest.value = null },
                        )
                    }
                }
            }
        }
    }
}

internal enum class EntryTarget { Schedule, Tomorrow, Homework, Power }
