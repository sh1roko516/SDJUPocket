package com.sh1roko.sdjupocket.modules

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import com.sh1roko.sdjupocket.contracts.station.StationService
import com.sh1roko.sdjupocket.data.local.OverviewItem
import com.sh1roko.sdjupocket.data.local.OverviewOption
import com.sh1roko.sdjupocket.data.local.SessionStore
import com.sh1roko.sdjupocket.di.ServiceLocator
import com.sh1roko.sdjupocket.ui.screen.Destination
import com.sh1roko.sdjupocket.ui.screen.StationSummary
import com.sh1roko.sdjupocket.ui.screen.station.StationCount
import kotlinx.coroutines.awaitCancellation

/** Share one account reader across windows. No document or login is created by binding. */
@Composable
internal fun stationReader(account: SessionStore.StationAccount): StationService? {
    if (account.activeProfile == null) return null
    val binding = ServiceLocator.station
    if (!binding.boundTo(account) || !binding.current()) return null
    return key(binding) {
        val reader by produceState<StationService?>(null) {
            try {
                binding.read {
                    value = this
                    awaitCancellation()
                }
            } finally {
                value = null
            }
        }
        reader
    }
}

internal fun stationSummary() = SummaryContent(
    destination = Destination.Station,
    source = { options, _ -> OverviewItem.Station.takeIf { options[OverviewOption.ParcelCount] } },
    manual = {
        val session = ServiceLocator.sessionStore
        val account = session.stationAccounts.collectAsState().value
        val reader = stationReader(account)
        SummaryRefresh(reader?.state?.collectAsState()?.value?.loading == true) { allowed ->
            if (allowed() && session.stationAccounts.value === account) reader?.invalidate()
        }
    },
) {
    val render: SummaryRenderer = { input ->
        val unavailable = "驿站页面已停用，可在内置组件中启用"
        Box(Modifier.fillMaxWidth()) {
            if (input.options[OverviewOption.ParcelCount]) {
                StationCount(input.inView) { count, hint ->
                    StationSummary(input.options, count, if (input.open == null) unavailable else hint, input.open)
                }
            } else StationSummary(
                input.options, null, if (input.open == null) unavailable else "查看身份码与包裹详情", input.open,
            )
        }
    }
    render
}
