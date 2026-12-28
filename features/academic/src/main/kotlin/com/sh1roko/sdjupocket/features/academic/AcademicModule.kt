package com.sh1roko.sdjupocket.features.academic

import com.sh1roko.sdjupocket.contracts.academic.*
import com.sh1roko.sdjupocket.platform.api.*
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

object AcademicCapabilities {
    const val MODULE_ID = "official.academic"
    private val version = Version(1, 0, 0)
    private val supported = VersionRange(version, Version(2, 0, 0))

    val storage = Offer(Key("campus.academic.storage", AcademicStorage::class), version)
    val source = Offer(Key("campus.academic.source", AcademicSource::class), version)
    val reader = Offer(Key("campus.academic.read", AcademicService::class), version)
    val storageNeed = Need(storage.key, supported)
    val sourceNeed = Need(source.key, supported)
}

class AcademicModule : PocketModule {
    override val descriptor = with(AcademicCapabilities) {
        Descriptor(
            id = MODULE_ID,
            version = reader.version,
            scope = Scope.ACCOUNT,
            provides = listOf(reader),
            requires = listOf(storageNeed),
            optional = listOf(sourceNeed),
        )
    }

    override fun create(inputs: Inputs): ModuleSession {
        val reader = with(AcademicCapabilities) {
            AcademicQueries(inputs.required(storageNeed), inputs.optional(sourceNeed))
        }
        return object : ModuleSession {
            override suspend fun start(outputs: Outputs) = outputs.bind(AcademicCapabilities.reader, reader)
            override suspend fun stop() = Unit
        }
    }
}

internal class AcademicQueries(
    storage: AcademicStorage,
    source: AcademicSource?,
    clock: () -> Long = System::currentTimeMillis,
) : AcademicService {
    override val exams: AcademicReader<List<ExamGroup>> = SectionReader(storage.exams, source, clock) { exams().byExamStatus() }
    override val plan: AcademicReader<TrainingPlan> = SectionReader(storage.plan, source, clock) { plan() }
    override val grades: AcademicReader<List<GradeTerm>> = SectionReader(storage.grades, source, clock) { previous ->
        val terms = grades()
        if (terms.none { it.problem != null }) return@SectionReader terms
        val bySemester = previous()?.data.orEmpty().associateBy { it.semester }
        terms.map { it.keepingPrevious(bySemester[it.semester]) }
    }
}

/** Serialize writes per section. Overlapping readers share the completed refresh, never another account's. */
private class SectionReader<T : Any>(
    private val cache: AcademicCache<T>,
    private val source: AcademicSource?,
    private val clock: () -> Long,
    private val load: suspend AcademicSource.(previous: suspend () -> AcademicSnapshot<T>?) -> T,
) : AcademicReader<T> {
    private class Local<T : Any>(val revision: Long, val snapshot: AcademicSnapshot<T>)
    private val latest = AtomicReference<Local<T>?>(null)
    private val pending = AtomicReference<CompletableDeferred<AcademicSnapshot<T>?>?>(null)

    override suspend fun cached(): AcademicSnapshot<T>? {
        while (true) {
            currentCoroutineContext().ensureActive()
            val revision = cache.revision
            val before = latest.get()
            // A partial grade write advances the index but omits failed terms. The in-memory
            // version can contain a newer, previously unsaved term than that index can restore.
            if (before?.revision == revision) return before.snapshot
            val stored = optionalCache { cache.read() }
            if (revision != cache.revision) continue
            if (stored == null) return latest.get()?.takeIf { it.revision == revision }?.snapshot
            if (latest.compareAndSet(before, Local(revision, stored))) return stored
        }
    }

    override suspend fun refresh(): AcademicSnapshot<T>? {
        val remote = source ?: return cached()
        while (true) {
            currentCoroutineContext().ensureActive()
            val inFlight = pending.get()
            if (inFlight != null) {
                try {
                    return inFlight.await()
                } catch (cancelled: CancellationException) {
                    // A closing window may have owned the call. Only live waiters may take over.
                    currentCoroutineContext().ensureActive()
                    continue
                }
            }
            val request = CompletableDeferred<AcademicSnapshot<T>?>()
            if (!pending.compareAndSet(null, request)) continue
            val result = runCatching { refreshFrom(remote) }
            pending.compareAndSet(request, null)
            result.fold(request::complete, request::completeExceptionally)
            return result.getOrThrow()
        }
    }

    private suspend fun refreshFrom(remote: AcademicSource): AcademicSnapshot<T>? {
        val revision = cache.revision
        val result = try {
            remote.load(::cached)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            if (revision != cache.revision) return cached()
            throw failure
        }
        currentCoroutineContext().ensureActive()
        if (revision != cache.revision) return cached()
        val now = clock()
        val synced = AcademicSnapshot(result, now, AcademicOrigin.SYNCED)
        var persisted = false
        optionalCache {
            cache.save(result, now, revision) {
                latest.set(Local(revision, synced))
                persisted = true
            }
        }
        if (revision != cache.revision) return cached()
        if (persisted) return synced
        return AcademicSnapshot(result, now, AcademicOrigin.UNSAVED).also { latest.set(Local(revision, it)) }
    }
}

/** A broken local row or full disk must not hide fresh data. Cancellation always wins. */
private suspend fun <T> optionalCache(block: suspend () -> T): T? {
    currentCoroutineContext().ensureActive()
    val result = try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }
    currentCoroutineContext().ensureActive()
    return result
}
