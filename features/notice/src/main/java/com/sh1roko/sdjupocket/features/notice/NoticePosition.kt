package com.sh1roko.sdjupocket.features.notice

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.saveable.Saver
import com.sh1roko.sdjupocket.contracts.notice.Headline
import com.sh1roko.sdjupocket.contracts.notice.NoticeCategory
import com.sh1roko.sdjupocket.contracts.notice.NoticeList
import com.sh1roko.sdjupocket.contracts.notice.NoticeSections
import java.security.MessageDigest

/** Inside the host's per-login saved state. Never retain article URLs, titles or access handles. */
internal class NoticePosition(
    private val school: String,
    category: NoticeCategory,
    val scroll: LazyListState = LazyListState(),
    private var article: ByteArray? = null,
) {
    var category = category
        private set

    fun switchTo(next: NoticeCategory) {
        close()
        scroll.requestScrollToItem(0)
        category = next
    }

    fun open(row: Headline) {
        article = fingerprint(row, MessageDigest.getInstance("SHA-256"))
    }

    fun close() {
        article = null
    }

    /** Only the newly published row is a valid handle after device or process recreation. */
    fun find(list: NoticeList): Headline? {
        val key = article ?: return null
        val digest = MessageDigest.getInstance("SHA-256")
        return list.items.firstOrNull { fingerprint(it, digest).contentEquals(key) }
    }

    private fun fingerprint(row: Headline, digest: MessageDigest) =
        digest.digest("$school\u0000${category.name}\u0000${row.url}".toByteArray())

    companion object {
        fun saver(school: String, sections: NoticeSections = NoticeSections.Default) = Saver<NoticePosition, Any>(
            save = {
                arrayListOf(
                    it.school, it.category.name, it.scroll.firstVisibleItemIndex,
                    it.scroll.firstVisibleItemScrollOffset, it.article ?: byteArrayOf(),
                )
            },
            restore = { saved -> restore(school, sections, saved) },
        )

        private fun restore(school: String, sections: NoticeSections, value: Any): NoticePosition? {
            if (value !is List<*> || value.size != 5 || value[0] != school) return null
            val category = sections.categories.find { it.name == value[1] } ?: return null
            val index = (value[2] as? Int)?.takeIf { it >= 0 } ?: return null
            val offset = (value[3] as? Int)?.takeIf { it >= 0 } ?: return null
            val key = value[4] as? ByteArray ?: return null
            if (key.isNotEmpty() && key.size != 32) return null
            return NoticePosition(school, category, LazyListState(index, offset), key.takeIf { it.isNotEmpty() })
        }
    }
}
