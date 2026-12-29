package com.sh1roko.sdjupocket.di

import android.content.Context
import com.sh1roko.sdjupocket.adapters.sdju.map.SdjuMapSource
import com.sh1roko.sdjupocket.contracts.map.CampusMapService
import com.sh1roko.sdjupocket.data.map.CampusMapStore
import com.sh1roko.sdjupocket.data.session.AccountLifetime
import com.sh1roko.sdjupocket.data.session.AccountOperation
import com.sh1roko.sdjupocket.features.map.MapCapabilities
import com.sh1roko.sdjupocket.features.map.MapRegistration
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleStore

/** Account activation controls lifetime only. No location or credential is passed to the map source. */
internal class MapHost(context: Context, accounts: AccountLifetime, modules: ModuleStore) {
    private val readers = AccountServices<CampusMapService>(
        accounts, modules, Builtin.Map, MapRegistration.reader.offer,
    ) { check ->
        val store = CampusMapStore(context, check, AccountOperation(accounts, modules, Builtin.Map))
        assembleModules(listOf(
            MapRegistration.reader.module,
            provider(MapCapabilities.cache) { store },
            provider(MapCapabilities.source) { SdjuMapSource(store::download) },
        ))
    }

    fun current() = readers.current()
}
