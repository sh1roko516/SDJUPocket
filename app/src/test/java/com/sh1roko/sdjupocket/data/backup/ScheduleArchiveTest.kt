package com.sh1roko.sdjupocket.data.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class ScheduleArchiveTest {
    private fun term(week: Int) = CourseBackup("2026-$week", 1L, """{"courses":[{"weekIndex":$week}]}""")

    @Test fun unreadableNewerTermCannotDisplaceAnExistingCalendar() {
        val valid = CourseBackup("2026-2027-1", 1, """{"2026-09-07":[{"type":0,"weekIndex":1}]}""")
        val bad = valid.copy(fetchedAt = 2, payload =
            """{"2026-09-07":[{"weekIndex":1,"context":"测试","startTime":"25:20"}]}""")
        val wrongTerm = valid.copy(term = "2026-2027-2")
        val legacy = term(0)
        assertEquals(listOf(valid, legacy), LocalScheduleArchive.preflight(listOf(valid, bad, wrongTerm, legacy)))
        assertTrue(RestoreReport(MergeResult(1, 0, 2, 2)).message.contains("已跳过 2 份"))
    }

    @Test fun checksAllTermsBeforeMergeAndKeepsLegacyWeekBounds() {
        LocalScheduleArchive.preflight(listOf(term(0), term(60)))
        for (week in listOf(-1, 61)) {
            assertThrows(IllegalArgumentException::class.java) {
                LocalScheduleArchive.preflight(listOf(term(1), term(week)))
            }
        }
    }
}
