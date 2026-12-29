package com.sh1roko.sdjupocket.di

import com.sh1roko.sdjupocket.automation.encodeStudyReminders
import com.sh1roko.sdjupocket.automation.studyReminders
import com.sh1roko.sdjupocket.contracts.study.*
import com.sh1roko.sdjupocket.data.local.SessionStore
import com.sh1roko.sdjupocket.data.remote.study.StudyWebClient
import com.sh1roko.sdjupocket.data.session.AccountOperation
import com.sh1roko.sdjupocket.data.session.StudyReadPermit
import com.sh1roko.sdjupocket.features.study.StudyCapabilities
import com.sh1roko.sdjupocket.features.study.StudyRegistration
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleStore
import com.sh1roko.sdjupocket.platform.runtime.ModuleRuntime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal fun studyRuntime(source: StudySource, reminders: StudyReminderStore? = null) =
    assembleModules(buildList {
        add(StudyRegistration.reader.module)
        add(provider(StudyCapabilities.source) { source })
        if (reminders != null) add(provider(StudyCapabilities.reminders) { reminders })
    })

/** No WebView, password or HTTP client is needed for reminder previews or delivery. */
internal fun studyRuntime(
    session: SessionStore,
    modules: ModuleStore,
    checkCurrent: () -> Unit,
): ModuleRuntime {
    val operation = AccountOperation(session.accounts, modules, Builtin.Study)
    val owner = session.loginName
    val generation = operation.generation
    val revision = session.studyRevisions.value
    // The lazy graph can be assembled after another window has already switched accounts.
    checkCurrent()
    val source = StudySource {
        withContext(Dispatchers.IO) {
            operation.check(coroutineContext)
            checkCurrent()
            coroutineContext[StudyReadPermit]?.check()
            StudyWebClient(session, revision = revision).also { checkCurrent() }
        }
    }
    return studyRuntime(source, object : StudyReminderStore {
        override suspend fun begin(): StudyReminderUpdate? = withContext(Dispatchers.IO) {
            operation.check(coroutineContext)
            coroutineContext[StudyReadPermit]?.check()
            val ticket = session.beginStudyRefresh(owner, generation, revision) ?: return@withContext null
            StudyReminderUpdate { assignments, now ->
                withContext(Dispatchers.IO) {
                    val snapshot = assignments?.let { encodeStudyReminders(owner, it, now) }
                    coroutineContext[StudyReadPermit]?.check()
                    operation.commit(coroutineContext) {
                        session.saveStudyReminders(owner, generation, ticket, snapshot)
                    }
                }
            }
        }

        override suspend fun read(now: Long): List<StudyDeadline>? = withContext(Dispatchers.IO) {
            operation.check(coroutineContext)
            checkCurrent()
            val raw = session.studyReminders ?: return@withContext null
            val results = studyReminders(owner, raw, now)?.map { StudyDeadline(it.id, it.at) }
            checkCurrent()
            results
        }
    })
}
