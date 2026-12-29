package com.sh1roko.sdjupocket.features.notice

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.saveable.SaverScope
import com.sh1roko.sdjupocket.contracts.notice.Headline
import com.sh1roko.sdjupocket.contracts.notice.NoticeCategory
import com.sh1roko.sdjupocket.contracts.notice.NoticeList
import com.sh1roko.sdjupocket.contracts.notice.NoticeSections
import org.junit.Assert.*
import org.junit.Test

class NoticePositionTest {
    private val row = Headline("Same heading", "", "https://portal.invalid/n/42")
    private val saver = NoticePosition.saver("school-a")

    private fun save(): List<*> {
        val position = NoticePosition("school-a", NoticeCategory.Week, LazyListState(7, 13))
        position.open(row)
        return with(saver) { SaverScope { true }.save(position) } as List<*>
    }

    @Test fun onlyTheRestoredSectionOfTheSameSchoolCanReopenTheArticle() {
        val bundle = save()
        assertFalse(bundle.contains(row.url))
        assertFalse(bundle.contains(row.title))
        assertNull(NoticePosition.saver("school-b").restore(bundle))
        val reduced = NoticeSections(NoticeCategory.School to "通知")
        assertNull(NoticePosition.saver("school-a", reduced).restore(bundle))
        val reordered = NoticeSections(NoticeCategory.Week to "本周", NoticeCategory.School to "动态")
        val restored = NoticePosition.saver("school-a", reordered).restore(bundle)!!
        assertEquals(NoticeCategory.Week, restored.category)
        assertEquals(7, restored.scroll.firstVisibleItemIndex)
        assertEquals(13, restored.scroll.firstVisibleItemScrollOffset)
        val published = row.copy()
        assertSame(published, restored.find(NoticeList(listOf(published), null)))
        val changed = bundle.mapIndexed { index, item -> if (index == 1) NoticeCategory.Campus.name else item }
        assertNull(saver.restore(changed)!!.find(NoticeList(listOf(published), null)))
        restored.close()
        assertNull(restored.find(NoticeList(listOf(published), null)))
    }

    @Test fun incompleteOrLegacyStateDoesNotRestoreEvenForTheOriginalSchool() {
        assertNull(saver.restore(ByteArray(32)))
        assertNull(saver.restore(save().drop(1)))
        assertNull(saver.restore(listOf("school-a", "Week", -1, 3, ByteArray(32))))
        assertNull(saver.restore(listOf("school-a", "Week", 0, 0, ByteArray(25))))
        assertNull(saver.restore(listOf("school-a", "removed", 2, 0, byteArrayOf())))
    }
}
