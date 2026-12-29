package com.sh1roko.sdjupocket.data.local.db

import android.content.ContentValues
import com.sh1roko.sdjupocket.school.SchoolId

/** The account ID belongs to this database. It must never come from an archive. */
internal data class SchoolAccountId(val school: SchoolId, val accountId: Long) {
    fun args(vararg tail: String) = arrayOf(accountId.toString(), school.value, *tail)

    fun bind(values: ContentValues) = values.apply {
        require(accountId >= 0L)
        put("accountId", accountId)
        put("schoolId", school.value)
    }

    companion object {
        const val WHERE = "accountId = ? AND schoolId = ?"
    }
}
