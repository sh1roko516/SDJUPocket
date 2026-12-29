package com.sh1roko.sdjupocket.data.local

import android.content.Context
import com.sh1roko.sdjupocket.contracts.notice.NoticeCategory
import com.sh1roko.sdjupocket.core.storage.DeviceCipher
import com.sh1roko.sdjupocket.school.SchoolId

/** Keep the original SDJU preference key and authenticated data byte-for-byte. */
internal class NoticeIndexOwner(val school: SchoolId, private val account: String) {
    init {
        require(account.isNotBlank())
    }

    fun key(category: NoticeCategory): String {
        val prefix = if (school == SchoolId.Sdju) "" else "school/${school.value}/"
        return "$prefix${category.name}/$account"
    }
}

internal class NoticeCache(context: Context, private val owner: NoticeIndexOwner) {
    private val prefs = context.getSharedPreferences("notice_lists", Context.MODE_PRIVATE)
    private val cipher = DeviceCipher("sdjupocket.notices.v1")
    val school get() = owner.school

    fun readPayload(category: NoticeCategory): String? {
        val key = owner.key(category)
        return prefs.getString(key, null)?.let { cipher.open(it, key) }
    }

    // KTX edit(commit = true) discards the boolean needed for the offline-save warning.
    @android.annotation.SuppressLint("UseKtx")
    fun prepareWrite(category: NoticeCategory, payload: String): () -> Unit {
        val key = owner.key(category)
        val encrypted = cipher.seal(payload, key)
        return { check(prefs.edit().putString(key, encrypted).commit()) }
    }
}
