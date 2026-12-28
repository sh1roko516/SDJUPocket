package com.sh1roko.sdjupocket.contracts.academic

import java.io.IOException

/** A locally written, user-facing message. Never attach server content, identifiers or URLs. */
class AcademicError(val notice: String) : IOException()

enum class AcademicOrigin { CACHE, SYNCED, UNSAVED }

/** Belongs to the account that opened the reader. Timestamps are epoch milliseconds. */
class AcademicSnapshot<T : Any>(
    val data: T,
    val fetchedAt: Long,
    val origin: AcademicOrigin = AcademicOrigin.CACHE,
)

/** Per-section local storage. No keys, account identifiers or database handles cross this boundary. */
interface AcademicCache<T : Any> {
    /** Bumps on an external replacement (e.g. restore). Reads of this value must not block. */
    val revision: Long get() = 0L
    suspend fun read(): AcademicSnapshot<T>?

    /**
     * Recheck the revision under the write lock. Skip superseded writes. Invoke [committed]
     * synchronously on success, before returning to a dispatcher that may have been cancelled.
     */
    suspend fun save(data: T, fetchedAt: Long, expectedRevision: Long, committed: () -> Unit)
}

class AcademicStorage(
    val exams: AcademicCache<List<ExamGroup>>,
    val grades: AcademicCache<List<GradeTerm>>,
    val plan: AcademicCache<TrainingPlan>,
)

/** The optional host adapter owns authentication, transport and school-specific parsing. */
interface AcademicSource {
    suspend fun exams(): List<ExamGroup>
    suspend fun grades(): List<GradeTerm>
    suspend fun plan(): TrainingPlan
}

interface AcademicReader<T : Any> {
    /** Never starts a remote read or waits for a refresh. Null means no usable local snapshot. */
    suspend fun cached(): AcademicSnapshot<T>?

    /** Offline-only hosts return a local snapshot or null. Online failures propagate to the caller. */
    suspend fun refresh(): AcademicSnapshot<T>?

    /** One load, including the cache lookup. Publish any interim snapshot in the caller's context. */
    suspend fun load(onCached: (AcademicSnapshot<T>) -> Unit): AcademicSnapshot<T>? {
        cached()?.let(onCached)
        return refresh()
    }
}

interface AcademicService {
    val exams: AcademicReader<List<ExamGroup>>
    val grades: AcademicReader<List<GradeTerm>>
    val plan: AcademicReader<TrainingPlan>
}
