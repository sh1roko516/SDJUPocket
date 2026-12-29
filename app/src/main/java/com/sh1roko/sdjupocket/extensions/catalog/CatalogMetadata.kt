package com.sh1roko.sdjupocket.extensions.catalog

import com.sh1roko.sdjupocket.extensions.PluginCodec
import com.sh1roko.sdjupocket.extensions.PluginObject
import java.security.PublicKey
import java.util.Collections

/** Common metadata and compatibility rules for both signed envelopes and plain community JSON. */
internal object CatalogMetadata {
    private const val MAX_LIFETIME = 31L * 24 * 60 * 60 * 1000
    private val hash = Regex("[a-f0-9]{64}")
    private val sourceId = Regex("[a-z][a-z0-9._-]{0,95}")
    private val pluginId = Regex("""[a-z][a-z0-9]*(\.[a-z][a-z0-9]*)+""")
    private val filename = Regex("""[a-zA-Z0-9][a-zA-Z0-9._-]{0,119}\.sdplugin""")
    private val timestamp = Regex("[1-9][0-9]{12}")

    fun parse(
        body: PluginObject, key: PublicKey?, fingerprint: String, previous: String?, contentHash: String,
    ): CatalogSnapshot {
        body.only("schema", "publicKey", "previousKey", "retiredKeys", "source", "contact", "review",
            "sequence", "issuedAtMillis", "expiresAtMillis", "entries")
        val source = body.string("source")
        require(sourceId.matches(source) && !reserved(source) && source != "local") { "目录来源标识无效或为保留名称" }
        val sequence = body.int("sequence")
        require(body.int("schema") == 1 && sequence > 0) { "目录格式或序号不支持" }
        val issued = body.time("issuedAtMillis")
        val expires = body.time("expiresAtMillis")
        require(expires - issued in 1L..MAX_LIFETIME) { "目录有效期须在 31 天以内" }
        val retired = if (key != null) body.strings("retiredKeys", 64) else {
            require("publicKey" !in body && "previousKey" !in body && "retiredKeys" !in body) {
                "未签名目录不能包含签名身份或轮换记录"
            }
            emptySet()
        }
        require(retired.all(hash::matches) && fingerprint !in retired &&
            (previous == null || previous in retired)) { "签名密钥已撤销或轮换记录不完整" }
        val items = body.list("entries")
        require(items.size <= 64) { "目录条目超过 64 项" }
        val entries = items.map {
            require(it is PluginObject) { "目录条目格式错误" }
            entry(it, source, issued, signed = key != null)
        }
        val snapshot = CatalogSnapshot(
            source, fingerprint, body.label("contact", 128), body.label("review", 256),
            sequence, issued, expires, Collections.unmodifiableList(entries), key, retired, previous, contentHash,
        )
        val channels = mutableSetOf<Pair<String, String>>()
        val authors = mutableMapOf<String, String>()
        val digests = mutableMapOf<Pair<String, String>, String>()
        val files = mutableMapOf<String, String>()
        for (e in entries) {
            require(channels.add(e.id to e.channel) && authors.getOrPut(e.id) { e.author } == e.author &&
                digests.getOrPut(e.id to e.version) { e.sha256 } == e.sha256 &&
                files.getOrPut(e.file.lowercase()) { e.sha256 } == e.sha256) { "目录存在重复条目或发布身份、内容冲突" }
            require(e.status != "active" || !snapshot.blocks(e.id, e.version)) { "目录仍在发布已撤回或不安全的版本" }
        }
        return snapshot
    }

    private fun entry(item: PluginObject, source: String, issued: Long, signed: Boolean): CatalogEntry {
        item.only("id", "name", "author", "version", "file", "sha256", "signature", "channel",
            "minSafeVersion", "status", "reason", "category", "dataUse", "changes", "apiMin", "apiMax",
            "size", "updatedAtMillis", "permissions", "revokedVersions")
        val id = item.string("id")
        require(id.length <= 96 && pluginId.matches(id) && !reserved(id)) { "插件标识无效或为保留名称" }
        val file = item.string("file")
        val digest = item.string("sha256")
        require(("signature" in item) == signed) { "扩展包签名与目录签名方式不一致" }
        val signature = if (signed) item.string("signature") else ""
        require(filename.matches(file) && ".." !in file && hash.matches(digest) &&
            (!signed || CatalogVerifier.base64(signature).size in 8..72)) { "插件文件名、摘要或签名格式无效" }
        val channel = item.string("channel")
        val status = item.string("status")
        require(channel == "stable" || channel == "preview") { "插件渠道不支持" }
        require(status in setOf("active", "delisted", "revoked")) { "插件发布状态不支持" }
        val reason = if ("reason" in item) item.label("reason", 256) else ""
        require(status == "active" || reason.isNotEmpty()) { "下架或撤回时需要提供原因" }
        val apiMin = item.int("apiMin")
        val apiMax = item.int("apiMax")
        val size = item.int("size")
        val updated = item.time("updatedAtMillis")
        require(apiMin in 1..apiMax && size in 1..PluginCodec.MAX_ARCHIVE_BYTES && updated <= issued) {
            "插件 API 范围、大小或更新时间无效"
        }
        val version = item.string("version")
        val minimum = item.string("minSafeVersion")
        PluginCodec.version(version)
        PluginCodec.version(minimum)
        val revoked = item.strings("revokedVersions", 32)
        revoked.forEach { PluginCodec.version(it) }
        val permissions = item.strings("permissions", 16)
        require(permissions.all { it.length <= 96 && pluginId.matches(it) }) { "插件权限标识无效" }
        return CatalogEntry(
            id, item.label("name", 64), source, item.label("author", 64), version, file, digest, channel,
            minimum, status, reason, item.label("category", 48), item.label("dataUse", 256),
            item.label("changes", 512), apiMin, apiMax, size, updated, permissions,
            if (status == "revoked") Collections.unmodifiableSet(revoked + version) else revoked,
            signature,
        )
    }

    private fun reserved(value: String) = value.substringBefore('.') in setOf("host", "official")

    private fun PluginObject.time(key: String): Long {
        val value = string(key)
        require(timestamp.matches(value)) { "目录时间必须是 13 位毫秒时间戳" }
        return value.toLong()
    }

    private fun PluginObject.strings(key: String, limit: Int): Set<String> {
        val items = list(key)
        require(items.size <= limit) { "目录列表过长" }
        val values = mutableSetOf<String>()
        for (item in items) require(item is String && values.add(item)) { "目录列表内容无效或重复" }
        return Collections.unmodifiableSet(values)
    }

    private fun PluginObject.label(key: String, max: Int): String = PluginCodec.label(string(key), max)
}
