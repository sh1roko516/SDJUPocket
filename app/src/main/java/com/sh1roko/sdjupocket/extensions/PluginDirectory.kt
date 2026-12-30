package com.sh1roko.sdjupocket.extensions

import com.sh1roko.sdjupocket.extensions.catalog.CatalogEntry
import com.sh1roko.sdjupocket.extensions.catalog.CatalogRemote
import com.sh1roko.sdjupocket.extensions.catalog.CatalogSnapshot
import com.sh1roko.sdjupocket.extensions.catalog.CatalogVerifier

/**
 * Account-local directory slots. Only the host allocates them. Numbers survive removal of a
 * neighbouring directory and never come from a URL, publisher name or plugin manifest.
 */
internal class CatalogKind private constructor(val slot: Int) {
    val isCommunity get() = slot > 0

    fun canSwitchFrom(other: CatalogKind?) = isCommunity && other?.isCommunity == true && this != other

    companion object {
        val Official = CatalogKind(0)
        val communities = (1..8).map(::CatalogKind)
        val Community = communities.first() // Original catalog-v1, including pre-URL installations.
        val entries = listOf(Official) + communities
    }
}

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
        else -> require(
            index.fingerprint != OfficialCatalog.FINGERPRINT && index.previousFingerprint != OfficialCatalog.FINGERPRINT,
        ) {
            "官方签名目录请从官方组件入口导入"
        }
    }
}

/** Compare trusted identities, never just display labels. A rotation cannot create a second binding. */
internal fun PluginState.checkDirectoryBinding(kind: CatalogKind, index: CatalogSnapshot, address: String?) {
    if (!kind.isCommunity) return
    for (bound in communitySources) {
        if (bound == kind) continue
        val other = directory(bound)
        val old = other.catalog
        if (old == null) {
            // A damaged index may have withdrawn the offered version. The installed pointer
            // can still identify its last signed publisher, even after a key rotation.
            if (index.signed) {
                val issuers = (index.retiredKeys + index.fingerprint).mapTo(mutableSetOf()) { "catalog:$it" }
                require(plugins.none {
                    it.installKind == bound && it.pkg.source == index.source && it.settingsIssuer in issuers
                }) { "来源 ${bound.slot} 的目录已损坏，请先处理原安装并解除绑定。" }
            }
            continue
        }
        val duplicate = when {
            address != null && address == other.indexUrl -> true
            index.source != old.source -> false
            index.signed && old.signed -> index.fingerprint == old.fingerprint ||
                index.fingerprint in old.retiredKeys || old.fingerprint in index.retiredKeys
            else -> !index.signed && !old.signed && address == null && other.indexUrl == null
        }
        require(!duplicate) { "已绑定到来源 ${bound.slot} · ${old.source}，请从该目录检查更新。" }
    }
}
