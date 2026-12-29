package com.sh1roko.sdjupocket.extensions

import com.sh1roko.sdjupocket.extensions.catalog.CatalogEntry
import com.sh1roko.sdjupocket.extensions.catalog.CatalogRemote
import com.sh1roko.sdjupocket.extensions.catalog.CatalogSnapshot
import com.sh1roko.sdjupocket.extensions.catalog.CatalogVerifier

/** The host chooses the trust domain before opening the file. A manifest cannot choose it. */
internal enum class CatalogKind { Community, Official }

internal data class PluginDirectory(
    val catalog: CatalogSnapshot? = null,
    val catalogDamaged: Boolean = false,
    val catalogImportedAtMillis: Long? = null,
    val channel: String = "stable",
    private val skipped: Set<String> = emptySet(),
    val indexUrl: String? = null,
) {
    fun isSkipped(entry: CatalogEntry) = entry.skipKey in skipped && entry in catalog?.entries.orEmpty()

    fun matchesIndex(bytes: ByteArray) =
        catalog != null && bytes.size <= CatalogVerifier.MAX_INDEX_BYTES && CatalogVerifier.digest(bytes) == catalog.contentHash

    /** The user, never the index itself, chooses the URL. Bind unsigned sources to a single delivery path. */
    fun checkIndexUrl(kind: CatalogKind, index: CatalogSnapshot, indexUrl: String?): String? {
        if (kind == CatalogKind.Official) {
            require(indexUrl == null) { "官方目录地址由应用提供" }
            return null
        }
        val incoming = indexUrl?.let(CatalogRemote::validateIndexUrl)
        val current = this.indexUrl
        if (catalog != null && !index.signed) {
            require(current == incoming) { "未签名目录只能通过原方式更新。更换来源前请先解除绑定。" }
        }
        require(current == null || incoming == null || current == incoming) { "请先解除原社区目录绑定再更换地址" }
        return incoming ?: current
    }
}

/** Only the pinned publisher's signature confers official status. IDs and source names are labels. */
internal fun checkCatalogKind(kind: CatalogKind, index: CatalogSnapshot) {
    when (kind) {
        CatalogKind.Official -> require(index.signed && index.fingerprint == OfficialCatalog.FINGERPRINT) {
            "官方组件目录与应用内置的发布身份不符"
        }
        CatalogKind.Community -> require(
            index.fingerprint != OfficialCatalog.FINGERPRINT && index.previousFingerprint != OfficialCatalog.FINGERPRINT,
        ) {
            "官方签名目录请从官方组件入口导入"
        }
    }
}
