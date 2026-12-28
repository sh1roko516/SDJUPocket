package com.sh1roko.sdjupocket.features.academic

import com.sh1roko.sdjupocket.contracts.academic.*
import com.sh1roko.sdjupocket.platform.api.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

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
    private val refreshLock = Mutex()
    @Volatile private var latest: AcademicSnapshot<T>? = null

    override suspend fun cached(): AcademicSnapshot<T>? {
        val stored = optionalCache { cache.read() }
        val recent = latest
        return if (stored != null && (recent == null || stored.fetchedAt >= recent.fetchedAt)) stored else recent
    }

    override suspend fun refresh(): AcademicSnapshot<T>? {
        val remote = source ?: return cached()
        val before = latest
        return refreshLock.withLock {
            val concurrent = latest
            if (concurrent != null && concurrent !== before) return@withLock concurrent
            val result = remote.load(::cached)
            currentCoroutineContext().ensureActive()
            val now = clock()
            val saved = optionalCache { cache.save(result, now) }
            val origin = if (saved == null) AcademicOrigin.UNSAVED else AcademicOrigin.SYNCED
            AcademicSnapshot(result, now, origin).also { latest = it }
        }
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
