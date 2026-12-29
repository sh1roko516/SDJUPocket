package com.sh1roko.sdjupocket.di

import com.sh1roko.sdjupocket.data.local.CredentialStore
import com.sh1roko.sdjupocket.data.local.SessionStore
import com.sh1roko.sdjupocket.data.remote.seat.SeatClient
import com.sh1roko.sdjupocket.data.remote.seat.SeatSession
import com.sh1roko.sdjupocket.features.seats.SeatCapabilities
import com.sh1roko.sdjupocket.features.seats.SeatRegistration
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleStore

internal class SeatHost(
    private val session: SessionStore,
    private val credentials: CredentialStore,
    private val modules: ModuleStore,
) {
    private val readers = AccountServices(session.accounts, modules, Builtin.Seats, SeatRegistration.reader.offer) { check ->
        assembleModules(listOf(
            SeatRegistration.reader.module,
            provider(SeatCapabilities.source) {
                check()
                SeatSession(session, credentials, check).source()
            },
        ))
    }

    fun open() = SeatClient(session, credentials, modules, readers.current())
}
