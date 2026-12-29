package com.sh1roko.sdjupocket.data.remote.elec

/** wx.login code 换来的短时 JWT，仅在宿主内使用。 */
class ElecAuthToken(
    val token: String,
    val expiresAtMillis: Long,
)
