package com.sh1roko.sdjupocket.extensions.catalog

import com.sh1roko.sdjupocket.extensions.PluginCodec
import java.security.PublicKey

/** Persist only after confirming the chosen directory and its signing status. */
internal class CatalogSnapshot(
    val source: String,
    val fingerprint: String,
    val contact: String,
    val review: String,
    val sequence: Int,
    val issuedAtMillis: Long,
    val expiresAtMillis: Long,
    val entries: List<CatalogEntry>,
    internal val key: PublicKey?,
    internal val retiredKeys: Set<String>,
    internal val previousFingerprint: String?,
    internal val contentHash: String,
) {
    val signed get() = key != null

    fun isFresh(nowMillis: Long = System.currentTimeMillis()) =
        nowMillis >= issuedAtMillis && nowMillis < expiresAtMillis

    /** Security decisions outlive expiry. Delisting alone only prevents new installs. */
    fun blocks(id: String, version: String): Boolean = entries.any {
        it.id == id && (version in it.revokedVersions ||
            PluginCodec.version(version) < PluginCodec.version(it.minSafeVersion))
    }

    internal fun requireSameRelease(id: String, version: String, digest: String) {
        require(entries.none { it.id == id && it.version == version && it.sha256 != digest }) {
            "同一版本在不同渠道或已安装记录中的内容不一致"
        }
    }

    internal fun requireSuccessorOf(old: CatalogSnapshot) {
        require(signed == old.signed) { "目录签名方式已变化，请先核对来源并解除原绑定" }
        require(source == old.source) { "来源与已信任的目录不同" }
        require(sequence > old.sequence && issuedAtMillis >= old.issuedAtMillis) { "目录序号或签发时间已回退" }
        require(retiredKeys.containsAll(old.retiredKeys)) { "目录遗漏了已撤销的签名密钥" }
        if (signed && fingerprint != old.fingerprint) {
            require(previousFingerprint == old.fingerprint) { "新签名密钥缺少已信任来源的轮换授权" }
        }
        for (prior in old.entries) {
            requireSameRelease(prior.id, prior.version, prior.sha256)
            val next = requireNotNull(entries.find { it.id == prior.id && it.channel == prior.channel }) {
                "目录须保留已发布条目并明确标注下架或撤回"
            }
            require(next.author == prior.author) { "插件作者身份已变化" }
            require(PluginCodec.version(next.version) >= PluginCodec.version(prior.version) &&
                (next.version != prior.version || next.sha256 == prior.sha256)) {
                "目录中的插件版本回退或同版本内容已变化"
            }
            require(PluginCodec.version(next.minSafeVersion) >= PluginCodec.version(prior.minSafeVersion) &&
                prior.revokedVersions.all { blocks(prior.id, it) }) { "目录遗漏了历史安全撤回" }
        }
    }
}

/** Author and source are display labels. Only a signing key can establish a publisher identity. */
internal data class CatalogEntry(
    val id: String,
    val name: String,
    val source: String,
    val author: String,
    val version: String,
    val file: String,
    val sha256: String,
    val channel: String,
    val minSafeVersion: String,
    val status: String,
    val reason: String,
    val category: String,
    val dataUse: String,
    val changes: String,
    val apiMin: Int,
    val apiMax: Int,
    val size: Int,
    val updatedAtMillis: Long,
    val permissions: Set<String>,
    val revokedVersions: Set<String>,
    internal val signature: String,
) {
    val compatible get() = PluginCodec.compatible(apiMin, apiMax, permissions)
    val installable get() = compatible && status == "active"
}
