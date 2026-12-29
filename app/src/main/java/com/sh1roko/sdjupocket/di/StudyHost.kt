package com.sh1roko.sdjupocket.di

import com.sh1roko.sdjupocket.platform.runtime.ModuleRuntime
import com.sh1roko.sdjupocket.automation.encodeStudyReminders
import com.sh1roko.sdjupocket.automation.studyReminders
import com.sh1roko.sdjupocket.contracts.study.*
import com.sh1roko.sdjupocket.data.local.SessionStore
import com.sh1roko.sdjupocket.data.remote.study.StudyWebClient
import com.sh1roko.sdjupocket.data.session.AccountOperation
import com.sh1roko.sdjupocket.features.study.StudyCapabilities
import com.sh1roko.sdjupocket.features.study.StudyRegistration
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal fun studyRuntime(source: StudySource, reminders: StudyReminderStore? = null) =
    assembleModules(buildList {
        add(StudyRegistration.reader.module)
        add(provider(StudyCapabilities.source) { source })
        if (reminders != null) add(provider(StudyCapabilities.reminders) { reminders })
    })

/** No WebView, password or HTTP client is needed for reminder previews or delivery. */
internal fun studyRuntime(session: SessionStore, modules: ModuleStore): ModuleRuntime {
    val operation = AccountOperation(session.accounts, modules, Builtin.Study)
    val owner = session.loginName
    val generation = operation.generation
    val revision = session.studyRevisions.value
    val source = StudySource {
        withContext(Dispatchers.IO) {
            operation.check(coroutineContext)
            if (revision != session.studyRevisions.value) throw CancellationException()
            StudyWebClient(session, revision = revision)
        }
    }
    return studyRuntime(source, object : StudyReminderStore {
        override suspend fun begin(): StudyReminderUpdate? = withContext(Dispatchers.IO) {
            operation.check(coroutineContext)
            val ticket = session.beginStudyRefresh(owner, generation, revision) ?: return@withContext null
            StudyReminderUpdate { assignments, now ->
                withContext(Dispatchers.IO) {
                    val snapshot = assignments?.let { encodeStudyReminders(owner, it, now) }
                    operation.commit(coroutineContext) {
                        session.saveStudyReminders(owner, generation, ticket, snapshot)
                    }
                }
            }
        }

        override suspend fun read(now: Long): List<StudyDeadline>? = withContext(Dispatchers.IO) {
            operation.check(coroutineContext)
            val raw = session.studyReminders ?: return@withContext null
            if (revision != session.studyRevisions.value) return@withContext null
            studyReminders(owner, raw, now)?.map { StudyDeadline(it.id, it.at) }
        }
    })
}
