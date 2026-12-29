package com.sh1roko.sdjupocket.di

import android.os.SystemClock
import com.sh1roko.sdjupocket.contracts.station.StationClock
import com.sh1roko.sdjupocket.contracts.station.StationService
import com.sh1roko.sdjupocket.data.local.SessionStore
import com.sh1roko.sdjupocket.features.station.StationCapabilities
import com.sh1roko.sdjupocket.features.station.StationRegistration
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleStore

/** Browser material never enters the graph. The profile change invalidates its binding. */
internal fun stationReaders(session: SessionStore, modules: ModuleStore): AccountServices<StationService> =
    AccountServices(
        session.accounts, modules, Builtin.Station,
        StationRegistration.reader.offer, session.stationAccounts,
    ) { checkCurrent ->
        checkCurrent()
        stationRuntime(StationClock(SystemClock::elapsedRealtime))
    }

internal fun stationRuntime(clock: StationClock) = assembleModules(
    listOf(StationRegistration.reader.module, provider(StationCapabilities.clock) { clock }),
)
