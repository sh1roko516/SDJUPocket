package com.sh1roko.sdjupocket.data.runtime

import org.json.JSONObject

/** One parser on both sides of IPC. JSONObject.optString also coerces JSON null into "null". */
internal object RuntimeReply {
    fun text(obj: JSONObject, key: String): String? =
        (obj.opt(key) as? String)?.trim()?.takeIf { it.isNotEmpty() && it != "null" }

    fun challenge(obj: JSONObject, requireOk: Boolean, now: Long = System.currentTimeMillis()): LoginChallenge? {
        if ((requireOk || obj.has("ok")) && !obj.optBoolean("ok")) return null
        val id = text(obj, "session_id") ?: return null
        val qr = text(obj, "qr_b64") ?: return null
        val seconds = obj.opt("expires_in")?.toString()?.toLongOrNull() ?: return null
        // Binder strings are UTF-16. Leave room for the envelope and other messages.
        if (seconds !in 1L..600L || id.length > 4096 || qr.length > 400_000) return null
        return LoginChallenge(id, qr, now + seconds * 1000)
    }

    fun loginCode(obj: JSONObject): String? {
        if (obj.has("ok") && !obj.optBoolean("ok")) return null
        if (obj.opt("ret")?.toString() != "0") return null
        return text(obj, "code")
    }

    fun currentAccount(obj: JSONObject): String? {
        if (obj.has("ok") && !obj.optBoolean("ok")) return null
        val direct = text(obj, "current")
        var marked: String? = null
        val accounts = obj.optJSONArray("accounts") ?: return direct
        for (i in 0 until accounts.length()) {
            val account = accounts.optJSONObject(i) ?: continue
            if (!account.optBoolean("current", false)) continue
            val id = text(account, "id") ?: return null
            if ((direct != null && direct != id) || (marked != null && marked != id)) return null
            marked = id
        }
        return direct ?: marked
    }
}
