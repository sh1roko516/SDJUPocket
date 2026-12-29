package com.sh1roko.sdjupocket.di

import com.sh1roko.sdjupocket.adapters.sdju.academic.SdjuAcademicSource
import com.sh1roko.sdjupocket.contracts.academic.AcademicError
import com.sh1roko.sdjupocket.contracts.academic.AcademicService
import com.sh1roko.sdjupocket.contracts.academic.AcademicSource
import com.sh1roko.sdjupocket.contracts.academic.AcademicStorage
import com.sh1roko.sdjupocket.data.local.CredentialStore
import com.sh1roko.sdjupocket.data.local.SessionStore
import com.sh1roko.sdjupocket.data.local.db.AcademicRestores
import com.sh1roko.sdjupocket.data.mapping.AcademicSection
import com.sh1roko.sdjupocket.data.mapping.hasValidSemesterKeys
import com.sh1roko.sdjupocket.data.remote.jwgl.JwglWeb
import com.sh1roko.sdjupocket.data.session.AcademicAccount
import com.sh1roko.sdjupocket.data.session.AccountLifetime
import com.sh1roko.sdjupocket.features.academic.AcademicCapabilities
import com.sh1roko.sdjupocket.features.academic.AcademicRegistration
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleStore
import com.sh1roko.sdjupocket.school.SchoolId
import com.sh1roko.sdjupocket.school.SchoolSources
import com.sh1roko.sdjupocket.school.SchoolVisit
import com.sh1roko.sdjupocket.school.SchoolVisits
import kotlinx.coroutines.currentCoroutineContext

internal fun academicRuntime(storage: AcademicStorage, source: AcademicSource? = null) =
    assembleModules(buildList {
        add(AcademicRegistration.reader.module)
        add(provider(AcademicCapabilities.storage) { storage })
        if (source != null) add(provider(AcademicCapabilities.source) { source })
    })

/** A native school may supply local records only. No global fallback to another school's login. */
internal class AcademicAdapter(private val open: ((AcademicAccount) -> AcademicSource)? = null) {
    fun bind(account: AcademicAccount): AcademicSource? {
        val factory = open ?: return null
        return object : AcademicSource {
            private val source by lazy { factory(account) }

            private suspend fun <T> online(fetch: suspend AcademicSource.() -> T): T {
                val context = currentCoroutineContext()
                account.check(context)
                val provider = source
                account.check(context)
                return provider.fetch().also { account.check(context) }
            }

            override suspend fun exams() = online { exams() }
            override suspend fun plan() = online { plan() }
            override suspend fun grades() = online {
                // Rejected cache saves still permit an in-memory result. Reject ambiguous
                // list keys here, before the reader can publish or reuse the response.
                grades().also {
                    if (!it.hasValidSemesterKeys()) throw AcademicError("成绩目录中的学期编号异常，请稍后刷新")
                }
            }
        }
    }
}

internal fun sdjuAcademics(session: SessionStore, credentials: () -> CredentialStore) = AcademicAdapter { account ->
    require(account.school == SchoolId.Sdju)
    SdjuAcademicSource {
        account.check()
        JwglWeb(session, credentials(), account)
    }
}

/** Observe only imports of the same column for the same school and login. */
internal class AcademicUpdates(
    private val school: SchoolId,
    private val owner: String,
    private val restores: () -> AcademicRestores,
) {
    val exams get() = restores().observe(school, owner, AcademicSection.Exams.key)
    val grades get() = restores().observe(school, owner, AcademicSection.Grades.key)
    val plan get() = restores().observe(school, owner, AcademicSection.Plan.key)
}

internal class AcademicBinding(
    private val visit: SchoolVisit<AcademicAdapter>,
    private val reader: AccountServices<AcademicService>.Binding,
    val updates: AcademicUpdates,
) {
    fun boundTo(window: SchoolSources.Visit<*>, generation: Long, activation: Any) =
        reader.boundTo(window, generation, activation)

    fun current() = visit.current() && reader.current()

    suspend fun <R> read(block: suspend AcademicService.() -> R): R = reader.read {
        visit.check()
        block().also { visit.check() }
    }
}

/** Share one lazy graph across windows. Its visit also determines which restore counters they watch. */
internal class AcademicSessions(
    private val accounts: AccountLifetime,
    modules: ModuleStore,
    private val schools: SchoolVisits<AcademicAdapter>,
    private val login: () -> String,
    displayName: () -> String,
    private val restores: () -> AcademicRestores,
    storage: (AcademicAccount) -> AcademicStorage,
) {
    private val services = AccountServices(
        accounts, modules, Builtin.Academic, AcademicRegistration.reader.offer, schools.state,
    ) { checkCurrent ->
        val visit = schools.capture()
        val account = AcademicAccount(accounts, modules, visit.key, login, displayName)
        // This code may run well after the window first captured its binding.
        checkCurrent()
        account.check()
        academicRuntime(storage(account), visit.adapter.bind(account))
    }

    fun current(): AcademicBinding {
        while (true) {
            val visit = schools.capture()
            val generation = accounts.generation
            val owner = login()
            val reader = services.current()
            if (generation == accounts.generation && reader.boundTo(visit.key)) {
                return AcademicBinding(visit, reader, AcademicUpdates(visit.id, owner, restores))
            }
        }
    }
}
