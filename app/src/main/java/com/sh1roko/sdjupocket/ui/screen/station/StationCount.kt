package com.sh1roko.sdjupocket.ui.screen.station

import android.os.SystemClock
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sh1roko.sdjupocket.data.remote.station.StationPage
import com.sh1roko.sdjupocket.di.ServiceLocator
import kotlinx.coroutines.delay

/** No identity barcode, parcel details or pickup codes leave the station page. */
internal class StationCountModel : ViewModel() {
    private class Count(val owner: String, val text: String, val checkedAt: Long)
    private var summary by mutableStateOf<Count?>(null)
    var revision by mutableIntStateOf(0)
        private set

    fun refresh() {
        summary = null
        revision++
    }

    fun current(profile: String): String? =
        summary?.takeIf { it.owner == profile && SystemClock.elapsedRealtime() - it.checkedAt < 180_000 }?.text

    fun accept(profile: String, result: PickupResult) {
        if (ServiceLocator.sessionStore.stationProfile != profile) return
        val text = when (result) {
            is PickupResult.Packages -> when {
                result.rows.isEmpty() -> "暂无待取包裹"
                result.limited -> "至少 ${result.rows.size} 件待取"
                else -> "${result.rows.size} 件待取"
            }
            PickupResult.LoginRequired -> "请重新登录淘宝"
            else -> "暂时无法获取待取件数"
        }
        summary = Count(profile, text, SystemClock.elapsedRealtime())
    }
}

@Composable
internal fun BoxScope.StationCount(
    active: Boolean,
    model: StationCountModel = viewModel(),
    content: @Composable (String?, String) -> Unit,
) {
    var resumed by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        resumed = true
        onPauseOrDispose { resumed = false }
    }
    val session = ServiceLocator.sessionStore
    val profile = session.stationAccounts.collectAsState().value.activeProfile
    if (profile == null) {
        content("淘宝账号未登录", "登录后查看待取包裹")
        return
    }
    key(profile, model.revision) {
        val summary = model.current(profile)
        if (active && resumed && summary == null) {
            // Avoid starting WebView during a tab transition or while scrolling past.
            var ready by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) {
                delay(450)
                ready = true
            }
            if (ready) {
                StationDocument(StationPage.Pending, profile, Modifier.matchParentSize(), use = StationUse.Summary) {
                    model.accept(profile, it)
                }
            }
        }
        content(summary, "查看身份码与包裹详情")
    }
}
