package com.sh1roko.sdjupocket.data.mapping

import com.sh1roko.sdjupocket.contracts.notice.NoticeCategory
import org.junit.Assert.*
import org.junit.Test

class NoticeIndexTest {
    private val old = """{"items":[["标题","12-01","https://ehall.sdju.edu.cn/a","部门"]],"next":"2","updated":100}"""

    @Test fun legacyMetadataAndPageCursorRoundTrip() {
        val index = decodeIndex(NoticeCategory.Campus, old)
        assertEquals("部门", index.items.single().source)
        assertEquals("2", index.next)
        assertEquals(100L, index.updated)
        assertEquals(index, decodeIndex(NoticeCategory.Campus, encodeIndex(index)))
    }

    @Test fun paginationCannotRoutePublicListsIntoAuthenticatedClient() {
        val index = decodeIndex(NoticeCategory.Week, old.replace("\"2\"", "\"https://ehall.sdju.edu.cn/b\""))
        assertNull(index.next)
        assertEquals(1, index.items.size)
        assertThrows(IllegalArgumentException::class.java) {
            decodeIndex(NoticeCategory.Campus, old.replace("ehall.sdju.edu.cn", "other.test"))
        }
    }

    @Test fun repeatedEntriesCollapseAndOldAuthenticationLinksAreRejected() {
        val index = decodeIndex(NoticeCategory.Campus, old)
        val twice = index.copy(items = index.items + index.items)
        assertEquals(index, decodeIndex(NoticeCategory.Campus, encodeIndex(twice)))
        assertThrows(IllegalArgumentException::class.java) {
            decodeIndex(NoticeCategory.Campus, old.replace("/a", "/a?ticket=example"))
        }
    }
}
