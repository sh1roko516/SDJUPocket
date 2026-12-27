package com.sh1roko.sdjupocket.ui.component

import android.app.Activity
import android.os.Build
import android.view.WindowManager
import androidx.annotation.RequiresApi
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import com.sh1roko.sdjupocket.data.local.SettingsStore
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** A navigation transition or a nested account page can have several privacy owners at once. */
internal class ScreenPrivacy(
    private val isSecure: () -> Boolean,
    private val setSecure: (Boolean) -> Unit,
) {
    private var blockers by mutableIntStateOf(0)
    private var observers by mutableIntStateOf(0)
    private var ownsFlag = false

    val shouldDetect get() = observers > 0 && blockers == 0

    fun enter(block: Boolean) {
        if (!block) {
            observers++
        } else if (++blockers == 1) {
            ownsFlag = !isSecure()
            if (ownsFlag) setSecure(true)
        }
    }

    fun leave(block: Boolean) {
        if (!block) {
            observers--
        } else if (--blockers == 0 && ownsFlag) {
            setSecure(false)
            ownsFlag = false
        }
    }
}

private val LocalPrivacy = staticCompositionLocalOf<ScreenPrivacy> { error("Missing ScreenshotHost") }

@Composable
internal fun SecureWindow() {
    val privacy = LocalPrivacy.current
    val context = LocalContext.current
    val store = remember(context) { SettingsStore.get(context) }
    val block = store.screenshotProtection.collectAsState().value
    DisposableEffect(privacy, block) {
        privacy.enter(block)
        onDispose { privacy.leave(block) }
    }
}

@Composable
internal fun ScreenshotHost(activity: Activity, content: @Composable () -> Unit) {
    val privacy = remember(activity) {
        val window = activity.window
        val flag = WindowManager.LayoutParams.FLAG_SECURE
        ScreenPrivacy(
            isSecure = { window.attributes.flags and flag != 0 },
            setSecure = { if (it) window.addFlags(flag) else window.clearFlags(flag) },
        )
    }
    Box(Modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalPrivacy provides privacy, content = content)
        if (Build.VERSION.SDK_INT >= 34 && privacy.shouldDetect) {
            CaptureReminder(activity, privacy, Modifier.align(Alignment.BottomCenter))
        }
    }
}

@RequiresApi(34)
@Composable
private fun CaptureReminder(activity: Activity, privacy: ScreenPrivacy, modifier: Modifier) {
    var captures by remember { mutableIntStateOf(0) }
    LifecycleStartEffect(activity, privacy) {
        var listening = true
        val callback = Activity.ScreenCaptureCallback {
            // A main-executor callback can already be queued when the user leaves the page.
            if (listening && privacy.shouldDetect) captures++
        }
        try {
            activity.registerScreenCaptureCallback(activity.mainExecutor, callback)
        } catch (_: SecurityException) {
            // A system restriction must not prevent access to the page.
            listening = false
        }
        onStopOrDispose {
            val registered = listening
            listening = false
            if (registered) activity.unregisterScreenCaptureCallback(callback)
            captures = 0
        }
    }
    LaunchedEffect(captures) {
        if (captures > 0) {
            delay(2_200)
            captures = 0
        }
    }
    AnimatedVisibility(
        visible = captures > 0,
        modifier = modifier.navigationBarsPadding().imePadding().padding(20.dp),
        enter = fadeIn(tween(160)) + slideInVertically(tween(190)) { it / 4 },
        exit = fadeOut(tween(150)),
    ) {
        val colors = MiuixTheme.colorScheme
        Text(
            "截图可能含隐私信息，分享前请遮挡",
            modifier = Modifier.background(colors.onSurface.copy(alpha = 0.9f), CircleShape)
                .padding(horizontal = 18.dp, vertical = 10.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
            style = MiuixTheme.textStyles.footnote2,
            color = colors.surface,
        )
    }
}
