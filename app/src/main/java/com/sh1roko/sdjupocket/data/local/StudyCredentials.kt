package com.sh1roko.sdjupocket.data.local

import com.sh1roko.sdjupocket.core.storage.DeviceCipher

/** Never put this in saved UI state or a generated toString(). */
internal class StudyCredentials(val account: String, val password: String) {
    init {
        require(account.isNotBlank() && account == account.trim() && account.length <= 30)
        require(password.isNotBlank() && password.length <= 20)
        require(account.none(Char::isISOControl) && password.none(Char::isISOControl))
    }

    fun seal(owner: String): String = cipher.seal("$account\u0000$password", owner)

    companion object {
        private val cipher = DeviceCipher("sdjupocket_study_credentials_v1")

        fun open(blob: String, owner: String): StudyCredentials {
            val fields = cipher.open(blob, owner).split('\u0000')
            require(fields.size == 2)
            return StudyCredentials(fields[0], fields[1])
        }
    }
}
