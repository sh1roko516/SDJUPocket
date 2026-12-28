package com.sh1roko.sdjupocket.features.academic

import com.sh1roko.sdjupocket.contracts.academic.*
import com.sh1roko.sdjupocket.platform.api.*
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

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
        val bySemester = previous?.data.orEmpty().associateBy { it.semester }
        terms.map { it.keepingPrevious(bySemester[it.semester]) }
    }
}

/** Serialize writes per section. Overlapping readers share the completed refresh, never another account's. */
private class SectionReader<T : Any>(
    private val cache: AcademicCache<T>,
    private val source: AcademicSource?,
    private val clock: () -> Long,
    private val fetch: suspend AcademicSource.(previous: AcademicSnapshot<T>?) -> T,
) : AcademicReader<T> {
    private class Local<T : Any>(val revision: Long, val snapshot: AcademicSnapshot<T>)
    private val latest = AtomicReference<Local<T>?>(null)
    // A local-only observer may join a disk read but must never wait for a network request.
    private class Lookup(val revision: Long) {
        val done = CompletableDeferred<Unit>()
    }
    private val reading = AtomicReference<Lookup?>(null)

    private class Request<T : Any>(val revision: Long) {
        val local = CompletableDeferred<AcademicSnapshot<T>?>()
        val result = CompletableDeferred<AcademicSnapshot<T>?>()
        @Volatile var committed: AcademicSnapshot<T>? = null
    }
    private val pending = AtomicReference<Request<T>?>(null)

    override suspend fun cached(): AcademicSnapshot<T>? {
        while (true) {
            currentCoroutineContext().ensureActive()
            val revision = cache.revision
            val before = latest.get()
            // A partial grade write advances the index but omits failed terms. The in-memory
            // version can contain a newer, previously unsaved term than that index can restore.
            if (before?.revision == revision) return before.snapshot
            val other = reading.get()
            if (revision != cache.revision) continue
            if (other != null && other.revision == revision) {
                try {
                    other.done.await()
                } catch (_: CancellationException) {
                    currentCoroutineContext().ensureActive()
                    continue
                }
            } else {
                val lookup = Lookup(revision)
                if (!reading.compareAndSet(other, lookup)) continue
                val result = runCatching {
                    if (before === latest.get() && revision == cache.revision) {
                        val stored = optionalCache { cache.read() }
                        if (stored != null && revision == cache.revision) latest.compareAndSet(before, Local(revision, stored))
                    }
                }
                reading.compareAndSet(lookup, null)
                result.fold(lookup.done::complete, lookup.done::completeExceptionally)
                result.getOrThrow()
            }
            currentCoroutineContext().ensureActive()
            val value = latest.get()
            if (revision == cache.revision) return value?.takeIf { it.revision == revision }?.snapshot
        }
    }

    override suspend fun load(
        expectedRevision: Long?,
        onlineAllowed: suspend () -> Boolean,
        onCached: (AcademicSnapshot<T>) -> Unit,
    ): AcademicSnapshot<T>? {
        val remote = source ?: return cached()
        // One admission spans the first disk read, a possible handover, and delivery to this window.
        val revision = expectedRevision ?: cache.revision
        while (true) {
            currentCoroutineContext().ensureActive()
            val other = pending.get()
            if (revision != cache.revision) return cached()
            if (other != null && other.revision == revision) {
                val previous = try {
                    other.local.await()
                } catch (_: CancellationException) {
                    currentCoroutineContext().ensureActive()
                    continue
                }
                if (revision != cache.revision) return cached()
                previous?.let(onCached)
                try {
                    val result = other.result.await()
                    currentCoroutineContext().ensureActive()
                    return if (revision == cache.revision) result else cached()
                } catch (_: CancellationException) {
                    // A closing window may have owned the call. Only live waiters may take over.
                    currentCoroutineContext().ensureActive()
                    continue
                } catch (failure: Exception) {
                    currentCoroutineContext().ensureActive()
                    if (revision != cache.revision) return cached()
                    throw failure
                }
            }
            val request = Request<T>(revision)
            if (!pending.compareAndSet(other, request)) continue
            val result = runCatching {
                val local = cached()
                request.local.complete(local)
                if (revision != cache.revision) return@runCatching cached()
                local?.let(onCached)
                currentCoroutineContext().ensureActive()
                if (revision != cache.revision) return@runCatching cached()
                val guard = AcademicReadGuard {
                    currentCoroutineContext().ensureActive()
                    if (!onlineAllowed() || revision != cache.revision) throw CancellationException("当前请求已失效")
                }
                refreshFrom(remote, request, local, guard)
            }
            pending.compareAndSet(request, null)
            result.onSuccess { request.result.complete(it) }.onFailure { failure ->
                request.local.completeExceptionally(failure)
                // Cancellation on the way back from IO must not cause a duplicate committed write.
                val saved = request.committed
                if (failure is CancellationException && saved != null) request.result.complete(saved)
                else request.result.completeExceptionally(failure)
            }
            currentCoroutineContext().ensureActive()
            return if (revision == cache.revision) result.getOrThrow() else cached()
        }
    }

    private suspend fun refreshFrom(
        remote: AcademicSource,
        request: Request<T>,
        previous: AcademicSnapshot<T>?,
        guard: AcademicReadGuard,
    ): AcademicSnapshot<T>? {
        val revision = request.revision
        val result = try {
            withContext(guard) {
                AcademicReadGuard.check()
                remote.fetch(previous).also { AcademicReadGuard.check() }
            }
        } catch (cancelled: CancellationException) {
            currentCoroutineContext().ensureActive()
            if (revision != cache.revision) return cached()
            throw cancelled
        } catch (failure: Exception) {
            if (revision != cache.revision) return cached()
            throw failure
        }
        currentCoroutineContext().ensureActive()
        if (revision != cache.revision) return cached()
        val now = clock()
        val synced = AcademicSnapshot(result, now, AcademicOrigin.SYNCED)
        optionalCache {
            cache.save(result, now, revision) {
                latest.set(Local(revision, synced))
                request.committed = synced
            }
        }
        if (revision != cache.revision) return cached()
        if (request.committed != null) return synced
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
