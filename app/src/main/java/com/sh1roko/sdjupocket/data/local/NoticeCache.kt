package com.sh1roko.sdjupocket.data.local

import android.content.Context
import com.sh1roko.sdjupocket.core.storage.DeviceCipher

/** Keep both the preference key and authenticated data bound to the category and account. */
internal class NoticeCache(context: Context, private val owner: String) {
    private val prefs = context.getSharedPreferences("notice_lists", Context.MODE_PRIVATE)
    private val cipher = DeviceCipher("sdjupocket.notices.v1")

    fun readPayload(category: String): String? {
        val key = "$category/$owner"
        return prefs.getString(key, null)?.let { cipher.open(it, key) }
    }

    // KTX edit(commit = true) discards the boolean needed for the offline-save warning.
    @android.annotation.SuppressLint("UseKtx")
    fun prepareWrite(category: String, payload: String): () -> Unit {
        val key = "$category/$owner"
        val encrypted = cipher.seal(payload, key)
        return { check(prefs.edit().putString(key, encrypted).commit()) }
    }
}
