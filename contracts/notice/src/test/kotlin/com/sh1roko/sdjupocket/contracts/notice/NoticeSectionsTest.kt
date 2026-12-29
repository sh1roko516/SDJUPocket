package com.sh1roko.sdjupocket.contracts.notice

import com.sh1roko.sdjupocket.contracts.notice.NoticeCategory.School
import com.sh1roko.sdjupocket.contracts.notice.NoticeCategory.Week
import org.junit.Assert.*
import org.junit.Test

class NoticeSectionsTest {
    @Test fun defaultsKeepAllExistingLabelsAndOrder() {
        assertEquals(NoticeCategory.entries, NoticeSections.Default.categories)
        assertEquals(listOf("校务公告", "一周安排", "校内通知"), NoticeSections.Default.labels)
    }

    @Test fun rejectEmptyMenusAndAmbiguousSelections() {
        assertThrows(IllegalArgumentException::class.java) { NoticeSections() }
        assertThrows(IllegalArgumentException::class.java) { NoticeSections(Week to " ") }
        assertThrows(IllegalArgumentException::class.java) { NoticeSections(Week to "甲", Week to "乙") }
        assertThrows(IllegalArgumentException::class.java) { NoticeSections(Week to "甲", School to " 甲 ") }
    }
}
