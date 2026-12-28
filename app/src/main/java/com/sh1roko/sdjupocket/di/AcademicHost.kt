package com.sh1roko.sdjupocket.di

import com.sh1roko.sdjupocket.adapters.sdju.academic.SdjuAcademicSource
import com.sh1roko.sdjupocket.contracts.academic.AcademicSource
import com.sh1roko.sdjupocket.contracts.academic.AcademicStorage
import com.sh1roko.sdjupocket.data.local.CredentialStore
import com.sh1roko.sdjupocket.data.local.SessionStore
import com.sh1roko.sdjupocket.data.local.db.AcademicRestores
import com.sh1roko.sdjupocket.data.local.db.AppDatabase
import com.sh1roko.sdjupocket.data.mapping.AcademicSection
import com.sh1roko.sdjupocket.data.remote.jwgl.JwglWeb
import com.sh1roko.sdjupocket.data.repository.AcademicLocalStore
import com.sh1roko.sdjupocket.data.session.AcademicAccount
import com.sh1roko.sdjupocket.features.academic.AcademicCapabilities
import com.sh1roko.sdjupocket.features.academic.AcademicRegistration
import com.sh1roko.sdjupocket.modules.ModuleStore
import com.sh1roko.sdjupocket.platform.runtime.ModuleRuntime

internal fun academicRuntime(storage: AcademicStorage, source: AcademicSource? = null) =
    assembleModules(buildList {
        add(AcademicRegistration.reader.module)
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

/** Observe restores for this login only. Resolving a column never opens the SQLite database. */
internal class AcademicUpdates(private val owner: String, private val restores: () -> AcademicRestores) {
    val exams get() = restores().observe(owner, AcademicSection.Exams.key)
    val grades get() = restores().observe(owner, AcademicSection.Grades.key)
    val plan get() = restores().observe(owner, AcademicSection.Plan.key)
}
