package com.sh1roko.sdjupocket.extensions

import com.sh1roko.sdjupocket.platform.api.Version

/**
 * One declaration for each independently granted read. The flag is a permanent position
 * in a stored pointer (0 is enabled), never an enum ordinal or a permission hierarchy.
 */
internal enum class PluginCapability(
    val capability: String,
    val permission: String,
    val minApi: Int,
    val flag: Int,
    val version: Version = Version(1, 0, 0),
) {
    Exams("academic.exams", PluginCodec.EXAMS_READ, minApi = 1, flag = 1),
    Course("schedule.next", PluginCodec.COURSE_READ, minApi = 2, flag = 2),
    Assignments("study.assignments", PluginCodec.ASSIGNMENTS_READ, minApi = 5, flag = 3),
    Week("schedule.week", PluginCodec.WEEK_READ, minApi = 6, flag = 4),
    ExamSummary("academic.exams.summary", PluginCodec.EXAM_SUMMARY_READ, minApi = 7, flag = 5);

    companion object {
        fun forPermission(permission: String) = entries.firstOrNull { it.permission == permission }
        fun forCapability(capability: String) = entries.firstOrNull { it.capability == capability }
    }
}
