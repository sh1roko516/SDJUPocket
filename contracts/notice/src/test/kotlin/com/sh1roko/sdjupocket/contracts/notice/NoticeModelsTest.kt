package com.sh1roko.sdjupocket.contracts.notice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NoticeModelsTest {
    private val first = Headline("First", "2026-02-01", "https://example.org/one")
    private val second = Headline("Second", "2026-02-02", "https://example.org/two")
    private val original = NoticeList(listOf(first), "2", updated = 100)

    @Test fun categoriesRetainLegacyStorageNames() {
        assertEquals(listOf("School", "Week", "Campus"), NoticeCategory.entries.map { it.name })
    }

    @Test fun paginationPreservesFirstPageTimeAndRetainsFirstOccurrence() {
        val batch = NoticeList(listOf(first.copy(title = "Duplicate"), second), "3", updated = 200)
        assertEquals(NoticeList(listOf(first, second), "3", updated = 100), original.append(batch))
        assertEquals(listOf(first), original.items)
    }

    @Test fun repeatedPagesAndCursorsStopPagination() {
        assertNull(original.append(NoticeList(listOf(first), "3")).next)
        assertNull(original.append(NoticeList(listOf(second), "2")).next)
        assertNull(original.append(NoticeList(emptyList(), null)).next)
    }
}
