package com.sh1roko.sdjupocket.data.local

import android.content.Context
import androidx.core.content.edit
import com.sh1roko.sdjupocket.data.remote.notices.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject

/** Only title metadata is persisted. Bind the ciphertext to the signed-in account and category. */
internal class NoticeCache(context: Context, private val owner: String) {
    private val prefs = context.getSharedPreferences("notice_lists", Context.MODE_PRIVATE)
    private val cipher = DeviceCipher("sdjupocket.notices.v1")
    private fun key(category: NoticeCategory) = category.name + "/" + owner

    fun read(category: NoticeCategory): NoticeList? = runCatching {
        val key = key(category)
        val blob = prefs.getString(key, null) ?: return null
        val obj = JSONObject(cipher.open(blob, key))
        val rows = obj.getJSONArray("items")
        require(rows.length() in 0..500)
        val items = List(rows.length()) {
            val row = rows.getJSONArray(it)
            val url = row.getString(2)
            require(url.toHttpUrlOrNull()?.isNoticeUrl() == true)
            Headline(row.getString(0), row.getString(1), url, row.getString(3))
        }
        NoticeList(items, obj.optString("next").ifBlank { null }, obj.getLong("updated"))
    }.getOrNull()

    fun write(category: NoticeCategory, list: NoticeList) {
        val key = key(category)
        val rows = JSONArray()
        if (list.items.size > 500) return
        list.items.forEach { rows.put(JSONArray().put(it.title).put(it.date).put(it.url).put(it.source)) }
        val obj = JSONObject().put("items", rows).put("next", list.next.orEmpty()).put("updated", list.updated)
        prefs.edit { putString(key, cipher.seal(obj.toString(), key)) }
    }
}
