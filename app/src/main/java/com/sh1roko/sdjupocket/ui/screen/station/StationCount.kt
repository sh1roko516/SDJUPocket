package com.sh1roko.sdjupocket.ui.screen.station

import android.os.SystemClock
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.sh1roko.sdjupocket.contracts.station.StationService
import com.sh1roko.sdjupocket.contracts.station.StationSummary
import com.sh1roko.sdjupocket.contracts.station.StationUpdate
import com.sh1roko.sdjupocket.data.remote.station.StationPage
import com.sh1roko.sdjupocket.di.ServiceLocator
import com.sh1roko.sdjupocket.modules.stationReader
import kotlinx.coroutines.delay

private fun StationSummary.text(): String = when (this) {
    is StationSummary.Ready -> when {
        count == 0 -> "暂无待取包裹"
        limited -> "至少 $count 件待取"
        else -> "$count 件待取"
    }
    StationSummary.LoginRequired -> "请核对淘宝登录状态"
    StationSummary.Unavailable -> "暂时无法获取待取件数"
}

@Composable
internal fun BoxScope.StationCount(
    active: Boolean,
    content: @Composable (String?, String) -> Unit,
) {
    val account = ServiceLocator.sessionStore.stationAccounts.collectAsState().value
    val profile = account.activeProfile
    if (profile == null) {
        content("淘宝账号未登录", "登录后查看待取包裹")
        return
    }
    var resumed by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        resumed = true
        onPauseOrDispose { resumed = false }
    }
    val reader = stationReader(account)
    val snapshot = reader?.state?.collectAsState()?.value
    val fresh = snapshot?.takeIf { it.expiresAt > SystemClock.elapsedRealtime() }
    if (active && resumed && reader != null && snapshot != null) {
        key(reader) {
            // The owner survives the loading-state publication. Releasing a row, window or
            // profile returns the ticket so another visible instance can take over.
            var ticket by remember { mutableStateOf<StationUpdate?>(null) }
            DisposableEffect(reader) {
                onDispose { ticket?.abandon() }
            }
            LaunchedEffect(snapshot) {
                if (snapshot.summary != null) {
                    delay((snapshot.expiresAt - SystemClock.elapsedRealtime()).coerceAtLeast(0))
                    reader.evictExpired(snapshot)
                } else if (!snapshot.loading) {
                    delay(450) // Do not open a WebView for cards scrolled past.
                    ticket = reader.tryBegin(snapshot)
                }
            }
            val pending = ticket
            if (pending != null && pending.current) key(pending) {
                StationDocument(StationPage.Pending, profile, Modifier.matchParentSize(), use = StationUse.Summary) {
                    pending.complete(it.toStationSummary())
                }
            }
        }
    }
    content(fresh?.summary?.text(), "查看身份码与包裹详情")
}

/** A detail page always needs its own parcel rows. Only the latest read may update the count. */
@Composable
internal fun PendingDocument(
    reader: StationService,
    profile: String,
    modifier: Modifier,
    onResult: (PickupResult) -> Unit,
) = key(reader) {
    var ticket by remember { mutableStateOf<StationUpdate?>(null) }
    DisposableEffect(reader) {
        val update = reader.begin()
        ticket = update
        onDispose { update.abandon() }
    }
    val pending = ticket
    if (pending != null) {
        StationDocument(StationPage.Pending, profile, modifier) {
            pending.complete(it.toStationSummary())
            onResult(it)
        }
    }
}
