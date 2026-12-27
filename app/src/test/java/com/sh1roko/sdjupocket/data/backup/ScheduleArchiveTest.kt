package com.sh1roko.sdjupocket.data.backup

import org.junit.Assert.assertThrows
import org.junit.Test

class ScheduleArchiveTest {
    private fun term(week: Int) = CourseBackup("2026-$week", 1L, """{"courses":[{"weekIndex":$week}]}""")

    @Test fun checksAllTermsBeforeMergeAndKeepsLegacyWeekBounds() {
        LocalScheduleArchive.preflight(listOf(term(0), term(60)))
        for (week in listOf(-1, 61)) {
            assertThrows(IllegalArgumentException::class.java) {
                LocalScheduleArchive.preflight(listOf(term(1), term(week)))
            }
        }
    }
}
