package com.sh1roko.sdjupocket.ui.viewmodel

import com.sh1roko.sdjupocket.data.remote.study.StudyAssignment
import com.sh1roko.sdjupocket.data.remote.study.StudyExam
import com.sh1roko.sdjupocket.data.remote.study.StudySignInRequired

internal class StudyBatch(
    val homework: Result<List<StudyAssignment>>,
    val courses: Result<Map<String, String>>,
    val exams: Result<List<StudyExam>>,
) {
    val bothListsExpired get() = homework.exceptionOrNull() is StudySignInRequired &&
        exams.exceptionOrNull() is StudySignInRequired
    val expired get() = listOf(homework, courses, exams).any { it.exceptionOrNull() is StudySignInRequired }
}

/** A restored password or a batch of expired endpoints consumes the same one-login budget. */
internal suspend fun loadStudyBatch(
    linked: Boolean,
    canRenew: Boolean,
    fetch: suspend () -> StudyBatch,
    renew: suspend () -> Boolean,
): StudyBatch? {
    if (linked) {
        val batch = fetch()
        if (!batch.expired || !canRenew) return batch
    }
    return if (canRenew && renew()) fetch() else null
}
