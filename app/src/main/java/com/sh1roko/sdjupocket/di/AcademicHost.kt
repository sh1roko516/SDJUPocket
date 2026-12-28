package com.sh1roko.sdjupocket.di

import com.sh1roko.sdjupocket.adapters.sdju.academic.SdjuAcademicSource
import com.sh1roko.sdjupocket.contracts.academic.AcademicSource
import com.sh1roko.sdjupocket.contracts.academic.AcademicStorage
import com.sh1roko.sdjupocket.data.local.CredentialStore
import com.sh1roko.sdjupocket.data.local.SessionStore
import com.sh1roko.sdjupocket.data.local.db.AppDatabase
import com.sh1roko.sdjupocket.data.remote.jwgl.JwglWeb
import com.sh1roko.sdjupocket.data.repository.AcademicLocalStore
import com.sh1roko.sdjupocket.data.session.AcademicAccount
import com.sh1roko.sdjupocket.features.academic.AcademicCapabilities
import com.sh1roko.sdjupocket.features.academic.AcademicModule
import com.sh1roko.sdjupocket.modules.ModuleStore
import com.sh1roko.sdjupocket.platform.runtime.ModuleRuntime

internal fun academicRuntime(storage: AcademicStorage, source: AcademicSource? = null) =
    assembleModules(buildList {
        add(AcademicModule())
        add(provider(AcademicCapabilities.storage) { storage })
        if (source != null) add(provider(AcademicCapabilities.source) { source })
    })

internal fun academicRuntime(
    session: SessionStore,
    db: AppDatabase,
    modules: ModuleStore,
    credentials: () -> CredentialStore,
): ModuleRuntime {
    val account = AcademicAccount(session, modules)
    val local = AcademicLocalStore(account, db)
    return academicRuntime(local.storage, SdjuAcademicSource { JwglWeb(session, credentials(), account) })
}
