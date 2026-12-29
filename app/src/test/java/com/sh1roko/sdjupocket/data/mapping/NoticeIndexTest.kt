package com.sh1roko.sdjupocket.data.mapping

import com.sh1roko.sdjupocket.adapters.sdju.notice.SdjuNoticeDirectory
import com.sh1roko.sdjupocket.contracts.notice.NoticeCategory
import com.sh1roko.sdjupocket.contracts.notice.NoticeDirectory
import com.sh1roko.sdjupocket.data.local.NoticeIndexOwner
import com.sh1roko.sdjupocket.school.SchoolId
import org.junit.Assert.*
import org.junit.Test

class NoticeIndexTest {
    private fun restore(category: NoticeCategory, payload: String) = decodeIndex(SchoolId.Sdju, category, payload, SdjuNoticeDirectory)
    private val old = """{"items":[["标题","12-01","https://ehall.sdju.edu.cn/a","部门"]],"next":"2","updated":100}"""

    @Test fun legacyMetadataAndPageCursorRoundTrip() {
        val index = restore(NoticeCategory.Campus, old)
        assertEquals("部门", index.items.single().source)
        assertEquals("2", index.next)
        assertEquals(100L, index.updated)
        assertEquals(index, restore(NoticeCategory.Campus, encodeIndex(SchoolId.Sdju, index)))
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
        val named = payload.replaceFirst("{", """{"school":"demo",""")
        val foreign = decodeIndex(SchoolId("demo"), NoticeCategory.Week, named, replacement)
        assertEquals("https://other.test/a", foreign.items.single().url)
        assertEquals("opaque", foreign.next)
    }

    @Test fun oldIndexesAreExclusiveToTheOriginalSchoolEvenOnTheSamePortal() {
        val destination = SchoolId("other")
        val current = restore(NoticeCategory.Campus, old)
        fun decode(school: SchoolId, raw: String) =
            decodeIndex(school, NoticeCategory.Campus, raw, SdjuNoticeDirectory)
        val other = encodeIndex(destination, current)
        assertEquals(current, decode(destination, other))
        assertThrows(IllegalArgumentException::class.java) { decode(destination, old) }
        assertThrows(IllegalArgumentException::class.java) { decode(SchoolId.Sdju, other) }
        assertThrows(IllegalArgumentException::class.java) { decode(destination, encodeIndex(SchoolId.Sdju, current)) }
        for (bad in listOf("null", "true", "42", "\"SDJU\"", "\"\"")) {
            val payload = old.replaceFirst("{", """{"school":$bad,""")
            assertThrows(IllegalArgumentException::class.java) { restore(NoticeCategory.Campus, payload) }
        }
    }

    @Test fun legacyKeysAndNewNamespacesRemainDisjointForEveryCategory() {
        val keys = mutableSetOf<String>()
        for (account in listOf("learner", "school/other/Week/learner", "other/learner")) {
            for (category in NoticeCategory.entries) {
                for (school in listOf(SchoolId.Sdju, SchoolId("other"), SchoolId("other.east"))) {
                    val key = NoticeIndexOwner(school, account).key(category)
                    if (school == SchoolId.Sdju) assertEquals("${category.name}/$account", key)
                    assertTrue(keys.add(key))
                }
            }
        }
    }

    @Test fun repeatedEntriesCollapseAndOldAuthenticationLinksAreRejected() {
        val index = restore(NoticeCategory.Campus, old)
        val twice = index.copy(items = index.items + index.items)
        assertEquals(index, restore(NoticeCategory.Campus, encodeIndex(SchoolId.Sdju, twice)))
        assertThrows(IllegalArgumentException::class.java) {
            restore(NoticeCategory.Campus, old.replace("/a", "/a?ticket=example"))
        }
    }
}
