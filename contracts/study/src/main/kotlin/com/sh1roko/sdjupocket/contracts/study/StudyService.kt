package com.sh1roko.sdjupocket.contracts.study

import java.time.Instant

/** One lazy, read-only source per round. A restored login opens a new source. */
fun interface StudySource {
    suspend fun open(): StudyRequests
}

interface StudyRequests {
    suspend fun assignments(): List<StudyAssignment>
    suspend fun courses(): Map<String, String>
    suspend fun exams(courses: Map<String, String>): List<StudyExam>
}

class StudyBatch(
    val homework: Result<List<StudyAssignment>>,
    val courses: Result<Map<String, String>>,
    val exams: Result<List<StudyExam>>,
) {
    val bothListsExpired get() = homework.exceptionOrNull() is StudySignInRequired &&
        exams.exceptionOrNull() is StudySignInRequired
    val expired get() = listOf(homework, courses, exams).any { it.exceptionOrNull() is StudySignInRequired }
}

/** A null list has not arrived in this update. A successful empty list clears old rows. */
class StudyProgress(
    val homework: List<StudyAssignment>?,
    val courses: Map<String, String>?,
    val fetchedAt: Instant?,
    val exams: List<StudyExam>? = null,
) {
    fun assignments(previous: List<StudyAssignment>?): List<StudyAssignment>? {
        val items = homework ?: previous
        if (courses.isNullOrEmpty()) return items
        return items?.map { item ->
            val name = courses[item.courseId]
            if (name == null || name == item.course) item else item.copy(course = name)
        }
    }
}

/** Only the host can map a reminder ID to a non-identifying, account-specific key. */
class StudyDeadline(val key: String, val deadline: Long)

fun interface StudyReminderUpdate {
    /** Null invalidates an older snapshot when homework could not be read. */
    suspend fun complete(homework: List<StudyAssignment>?, fetchedAt: Long)
}

interface StudyReminderStore {
    suspend fun begin(): StudyReminderUpdate?
    suspend fun read(now: Long): List<StudyDeadline>?
}

enum class StudyRenewal { SUCCESS, RETRY_LATER, VERIFICATION, BROWSER_UNSUPPORTED }

/** A partial response and the renewal outcome belong to the same round, including for waiters. */
class StudyRefresh(val batch: StudyBatch?, val renewal: StudyRenewal? = null) {
    val pauseRenewal: Boolean get() = when (renewal) {
        StudyRenewal.RETRY_LATER -> false
        StudyRenewal.VERIFICATION, StudyRenewal.BROWSER_UNSUPPORTED -> true
        else -> batch?.expired == true
    }
}

interface StudyService {
    /** User interaction, credentials and cookies are confined to the host renewal callback. */
    suspend fun refresh(
        linked: Boolean,
        canRenew: Boolean,
        renew: suspend () -> StudyRenewal,
        progress: (StudyProgress) -> Unit,
    ): StudyRefresh

    /** Read a verified local snapshot without opening a web client or refreshing the login. */
    suspend fun deadlines(now: Long): List<StudyDeadline>?
}
