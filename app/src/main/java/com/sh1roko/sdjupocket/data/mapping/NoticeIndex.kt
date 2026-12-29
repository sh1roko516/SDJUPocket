package com.sh1roko.sdjupocket.data.mapping

import com.sh1roko.sdjupocket.contracts.notice.Headline
import com.sh1roko.sdjupocket.contracts.notice.NoticeCategory
import com.sh1roko.sdjupocket.contracts.notice.NoticeDirectory
import com.sh1roko.sdjupocket.contracts.notice.NoticeIndexStore
import com.sh1roko.sdjupocket.contracts.notice.NoticeList
import com.sh1roko.sdjupocket.core.common.boundedJsonObject
import com.sh1roko.sdjupocket.data.local.NoticeCache
import com.sh1roko.sdjupocket.school.SchoolId
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject

internal fun NoticeCache.read(category: NoticeCategory, directory: NoticeDirectory): NoticeList? {
    return try {
        decodeIndex(school, category, readPayload(category) ?: return null, directory)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null // A corrupt entry should never prevent a fresh request.
    }
}

internal fun NoticeCache.prepareWrite(
    category: NoticeCategory,
    list: NoticeList,
    directory: NoticeDirectory,
): () -> Unit {
    require(list.items.size <= NoticeIndexStore.MAX_ITEMS)
    require(list.items.all { it.title.isNotBlank() && directory.acceptsHeadline(it.url) })
    require(list.next?.let { directory.acceptsCursor(category, it) } != false)
    return prepareWrite(category, encodeIndex(school, list))
}

internal fun encodeIndex(school: SchoolId, list: NoticeList): String {
    val rows = JSONArray()
    list.items.forEach { rows.put(JSONArray().put(it.title).put(it.date).put(it.url).put(it.source)) }
    return JSONObject().put("school", school.value).put("items", rows)
        .put("next", list.next.orEmpty()).put("updated", list.updated).toString()
}

internal fun decodeIndex(
    school: SchoolId,
    category: NoticeCategory,
    payload: String,
    directory: NoticeDirectory,
): NoticeList {
    val obj = boundedJsonObject(payload, maxDepth = 3)
    // An explicit null or malformed marker must not be treated as a pre-upgrade record.
    require(if (obj.has("school")) obj.opt("school") == school.value else school == SchoolId.Sdju)
    val rows = obj.getJSONArray("items")
    require(rows.length() <= NoticeIndexStore.MAX_ITEMS)
    val items = List(rows.length()) {
        val row = rows.getJSONArray(it)
        require(row.length() == 4)
        fun field(index: Int) = requireNotNull(row.opt(index) as? String)
        val title = field(0)
        val url = field(2)
        require(title.isNotBlank() && directory.acceptsHeadline(url))
        Headline(title, field(1), url, field(3))
    }
    val next = (obj.opt("next") as? String)?.takeIf { it.isNotEmpty() && directory.acceptsCursor(category, it) }
    return NoticeList(items.distinctBy { it.url }, next, obj.getLong("updated"))
}
