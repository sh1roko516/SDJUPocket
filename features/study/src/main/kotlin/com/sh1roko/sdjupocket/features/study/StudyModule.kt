package com.sh1roko.sdjupocket.features.study

import com.sh1roko.sdjupocket.contracts.study.*
import com.sh1roko.sdjupocket.platform.api.*
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

object StudyCapabilities {
    const val MODULE_ID = "official.study"
    private val version = Version(1, 0, 0)
    private val supported = VersionRange(version, Version(2, 0, 0))

    val source = Offer(Key("campus.study.source", StudySource::class), version)
    val reminders = Offer(Key("campus.study.reminders", StudyReminderStore::class), version)
    val reader = Offer(Key("campus.study.read", StudyService::class), version)
    val sourceNeed = Need(source.key, supported)
    val reminderNeed = Need(reminders.key, supported)
}

class StudyModule : PocketModule {
    override val descriptor = with(StudyCapabilities) {
        Descriptor(
            id = MODULE_ID,
            version = reader.version,
            scope = Scope.ACCOUNT,
            provides = listOf(reader),
            requires = listOf(sourceNeed),
            optional = listOf(reminderNeed),
        )
    }

    override fun create(inputs: Inputs): ModuleSession {
        val service = with(StudyCapabilities) {
            StudyQueries(inputs.required(sourceNeed), inputs.optional(reminderNeed))
        }
        return object : ModuleSession {
            override suspend fun start(outputs: Outputs) = outputs.bind(StudyCapabilities.reader, service)
            override suspend fun stop() = Unit
        }
    }
}

internal class StudyQueries(
    private val source: StudySource,
    private val reminders: StudyReminderStore?,
    private val clock: () -> Instant = Instant::now,
) : StudyService {
    private val renewal = Mutex()
    private class Attempt(val succeeded: Boolean)
    @Volatile private var lastAttempt: Attempt? = null

    override suspend fun deadlines(now: Long) = reminders?.read(now)

    override suspend fun refresh(
        linked: Boolean,
        canRenew: Boolean,
        renew: suspend (partial: Boolean) -> Boolean,
        progress: (StudyProgress) -> Unit,
    ): StudyBatch? {
        val before = lastAttempt
        return loadStudyBatch(linked, canRenew, { fetch(progress) }) { partial ->
            renewal.withLock {
                // A second window may have completed renewal while this batch was waiting.
                val other = lastAttempt
                if (other !== before && other != null) other.succeeded
                else renew(partial).also { lastAttempt = Attempt(it) }
            }
        }
    }

    private suspend fun fetch(progress: (StudyProgress) -> Unit): StudyBatch = coroutineScope {
        ensureActive()
        val requests = source.open()
        val ticket = attempt { reminders?.begin() }.getOrNull()
        val courses = async { attempt { requests.courses() } }
        val exams = async {
            val names = courses.await().getOrDefault(emptyMap())
            attempt { requests.exams(names) }
        }
        val homework = attempt { requests.assignments() }
        val now = clock()
        val fetchedAt = now.takeIf { homework.isSuccess }
        ensureActive()
        if (!courses.isCompleted && homework.isSuccess) {
            progress(StudyProgress(homework.getOrNull(), null, fetchedAt))
        }
        // Optional local reminders cannot hold the page hostage to a storage error.
        if (ticket != null) attempt { ticket.complete(homework.getOrNull(), now.toEpochMilli()) }
        val courseResult = courses.await()
        ensureActive()
        progress(StudyProgress(homework.getOrNull(), courseResult.getOrNull(), fetchedAt))
        StudyBatch(homework, courseResult, exams.await())
    }

    private suspend fun <T> attempt(block: suspend () -> T): Result<T> = try {
        currentCoroutineContext().ensureActive()
        Result.success(block())
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Result.failure(error)
    }
}

/** A restored password or a batch of expired endpoints consumes the same one-login budget. */
internal suspend fun loadStudyBatch(
    linked: Boolean,
    canRenew: Boolean,
    fetch: suspend () -> StudyBatch,
    renew: suspend (partial: Boolean) -> Boolean,
): StudyBatch? {
    if (linked) {
        val batch = fetch()
        if (!batch.expired || !canRenew) return batch
        // One endpoint can require verification while the other still works. Keep the
        // usable list even if the host cannot renew, and never submit credentials twice.
        val partial = batch.homework.isSuccess || batch.exams.isSuccess
        return if (renew(partial)) fetch() else batch.takeIf { partial }
    }
    return if (canRenew && renew(false)) fetch() else null
}
