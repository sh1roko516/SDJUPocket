package com.sh1roko.sdjupocket.data.mapping

import com.sh1roko.sdjupocket.data.local.NoticeCache
import com.sh1roko.sdjupocket.contracts.notice.Headline
import com.sh1roko.sdjupocket.contracts.notice.NoticeCategory
import com.sh1roko.sdjupocket.contracts.notice.NoticeList
import com.sh1roko.sdjupocket.data.remote.notices.PUBLIC
import com.sh1roko.sdjupocket.data.remote.notices.isNoticeIndexUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject

private const val MAX_HEADLINES = 500

internal fun NoticeCache.read(category: NoticeCategory): NoticeList? = runCatching {
    decodeIndex(category, readPayload(category.name) ?: return null)
}.getOrNull()

internal fun NoticeCache.prepareWrite(category: NoticeCategory, list: NoticeList): () -> Unit {
    require(list.items.size <= MAX_HEADLINES)
    return prepareWrite(category.name, encodeIndex(list))
}

internal fun encodeIndex(list: NoticeList): String {
    val rows = JSONArray()
    list.items.forEach { rows.put(JSONArray().put(it.title).put(it.date).put(it.url).put(it.source)) }
    return JSONObject().put("items", rows).put("next", list.next.orEmpty()).put("updated", list.updated).toString()
}

internal fun decodeIndex(category: NoticeCategory, payload: String): NoticeList {
    val obj = JSONObject(payload)
    val rows = obj.getJSONArray("items")
    require(rows.length() <= MAX_HEADLINES)
    val items = List(rows.length()) {
        val row = rows.getJSONArray(it)
        val url = row.getString(2)
        require(url.toHttpUrlOrNull()?.isNoticeIndexUrl() == true)
        Headline(row.getString(0), row.getString(1), url, row.getString(3))
    }
    val next = obj.optString("next").takeIf { cursor ->
        if (category == NoticeCategory.Campus) (cursor.toIntOrNull() ?: 0) > 0
        else cursor.toHttpUrlOrNull()?.let { it.isNoticeIndexUrl() && it.host == PUBLIC } == true
    }
    return NoticeList(items.distinctBy { it.url }, next, obj.getLong("updated"))
}
