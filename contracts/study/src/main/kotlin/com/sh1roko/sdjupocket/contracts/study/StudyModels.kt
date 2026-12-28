package com.sh1roko.sdjupocket.contracts.study

import java.io.IOException
import java.time.Duration
import java.time.Instant

data class StudyAssignment(
    val title: String,
    val course: String,
    val courseId: String?,
    val deadline: Instant,
    val approximateDeadline: Boolean,
    /** Present only for a confirmed pending state and an absolute deadline. */
    val reminderId: String? = null,
) {
    override fun toString() = "StudyAssignment(redacted)"

    fun isDue(now: Instant) = deadline.isAfter(now)

    fun isUrgent(now: Instant) = isDue(now) && Duration.between(now, deadline) < Duration.ofHours(24)
}

data class StudyExam(
    val title: String,
    val course: String,
    val time: String,
    val status: String,
) {
    override fun toString() = "StudyExam(redacted)"
}

class StudyPageChangedException : IOException()

class StudySignInRequired : IOException()
