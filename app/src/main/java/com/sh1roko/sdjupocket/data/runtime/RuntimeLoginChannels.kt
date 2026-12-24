package com.sh1roko.sdjupocket.data.runtime

import org.json.JSONObject

/** One login channel advertised by WeAppDev 2.4.0's Rust runtime. */
internal data class RuntimeLoginChannel(
    val id: String,
    val name: String,
    val enabled: Boolean,
    val available: Boolean,
    val supportsAutoRefresh: Boolean,
    val isDefault: Boolean,
)

/**
 * Chooses which login channel the host should ask for a QR session.
 *
 * WeAppDev 2.4.0 exposes `wmpf_login_channels` and starts a QR only for a named channel.
 * The host has no channel picker: prefer the runtime's default among enabled, available
 * channels, then the other enabled channels, preferring those that support auto refresh.
 */
internal object RuntimeLoginChannels {
    val fallbackOrder = listOf("pcmgr", "qbbrowser")

    fun parseDocument(raw: String?): Pair<String?, List<RuntimeLoginChannel>>? {
        val root = runCatching { JSONObject(raw.orEmpty()) }.getOrNull() ?: return null
        val array = root.optJSONArray("channels") ?: return null
        val channels = ArrayList<RuntimeLoginChannel>(array.length())
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val id = item.optString("id").trim()
            if (id.isEmpty()) continue
            channels += RuntimeLoginChannel(
                id = id,
                name = item.optString("name").ifBlank { id },
                enabled = item.optBoolean("enabled", true),
                available = item.optBoolean("available", true),
                supportsAutoRefresh = item.optBoolean("supportsAutoRefresh", true),
                isDefault = item.optBoolean("isDefault", false),
            )
        }
        if (channels.isEmpty()) return null
        val defaultChannel = root.optString("default_channel").trim()
            .ifBlank { channels.firstOrNull { it.isDefault }?.id.orEmpty() }
            .ifBlank { channels.first().id }
        return defaultChannel to channels
    }

    fun candidates(raw: String?): List<String> {
        val document = parseDocument(raw) ?: return fallbackOrder
        val (defaultChannel, channels) = document
        val selectable = channels.filter { it.enabled && it.available }
        // All channels disabled or unavailable is a real answer, not a parse failure.
        return selectable
            .sortedWith(
                compareBy<RuntimeLoginChannel> { if (it.id == defaultChannel) 0 else 1 }
                    .thenBy { if (it.supportsAutoRefresh) 0 else 1 }
            )
            .map { it.id }
            .distinct()
    }

    fun isSelectable(raw: String?, id: String): Boolean {
        val (_, channels) = parseDocument(raw) ?: return false
        return channels.any { it.id == id && it.enabled && it.available }
    }
}
