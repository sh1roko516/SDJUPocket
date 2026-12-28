package com.sh1roko.sdjupocket.data.mapping

import com.sh1roko.sdjupocket.adapters.sdju.notice.SdjuNoticeDirectory
import com.sh1roko.sdjupocket.contracts.notice.NoticeCategory
import com.sh1roko.sdjupocket.contracts.notice.NoticeDirectory
import org.junit.Assert.*
import org.junit.Test

class NoticeIndexTest {
    private fun restore(category: NoticeCategory, payload: String) = decodeIndex(category, payload, SdjuNoticeDirectory)
    private val old = """{"items":[["标题","12-01","https://ehall.sdju.edu.cn/a","部门"]],"next":"2","updated":100}"""

    @Test fun legacyMetadataAndPageCursorRoundTrip() {
        val index = restore(NoticeCategory.Campus, old)
        assertEquals("部门", index.items.single().source)
        assertEquals("2", index.next)
        assertEquals(100L, index.updated)
        assertEquals(index, restore(NoticeCategory.Campus, encodeIndex(index)))
    }

    @Test fun paginationCannotRoutePublicListsIntoAuthenticatedClient() {
        val index = restore(NoticeCategory.Week, old.replace("\"2\"", "\"https://ehall.sdju.edu.cn/b\""))
        assertNull(index.next)
        assertEquals(1, index.items.size)
        assertThrows(IllegalArgumentException::class.java) {
            restore(NoticeCategory.Campus, old.replace("ehall.sdju.edu.cn", "other.test"))
        }
    }

    @Test fun restoreDropsOnlyTheInvalidCursorAndDoesNotHardcodeSchoolDomains() {
        val school = old.replace("\"2\"", "\"https://www.sdju.edu.cn/xwgg/list2.htm\"")
        val restored = restore(NoticeCategory.School, school)
        assertNotNull(restored.next)
        assertEquals(restored.copy(next = null), restore(NoticeCategory.Week, school))
        val replacement = object : NoticeDirectory {
            override fun acceptsHeadline(address: String) = address == "https://other.test/a"
            override fun acceptsCursor(category: NoticeCategory, cursor: String) = cursor == "opaque"
            override fun categoryUrl(category: NoticeCategory) = error("must not open a category")
            override fun canOpen(address: String) = error("must not open a browser")
        }
        val payload = old.replace("ehall.sdju.edu.cn", "other.test").replace("\"2\"", "\"opaque\"")
        val foreign = decodeIndex(NoticeCategory.Week, payload, replacement)
        assertEquals("https://other.test/a", foreign.items.single().url)
        assertEquals("opaque", foreign.next)
    }

    @Test fun repeatedEntriesCollapseAndOldAuthenticationLinksAreRejected() {
        val index = restore(NoticeCategory.Campus, old)
        val twice = index.copy(items = index.items + index.items)
        assertEquals(index, restore(NoticeCategory.Campus, encodeIndex(twice)))
        assertThrows(IllegalArgumentException::class.java) {
            restore(NoticeCategory.Campus, old.replace("/a", "/a?ticket=example"))
        }
    }
}
