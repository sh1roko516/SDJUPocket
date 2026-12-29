package com.sh1roko.sdjupocket.extensions

import com.sh1roko.sdjupocket.extensions.catalog.CatalogEntry
import com.sh1roko.sdjupocket.extensions.catalog.CatalogSnapshot

/** The host chooses the trust domain before opening the file. A manifest cannot choose it. */
internal enum class CatalogKind { Community, Official }

internal data class PluginDirectory(
    val catalog: CatalogSnapshot? = null,
    val catalogDamaged: Boolean = false,
    val catalogImportedAtMillis: Long? = null,
    val channel: String = "stable",
    private val skipped: Set<String> = emptySet(),
) {
    fun isSkipped(entry: CatalogEntry) = entry.source == catalog?.source && entry.skipKey in skipped
}

private fun reserved(value: String) = value == OfficialCatalog.SOURCE || value.startsWith(OfficialCatalog.PREFIX)

/** Called only after signature verification, both on import and when restoring a saved snapshot. */
internal fun checkCatalogKind(kind: CatalogKind, index: CatalogSnapshot) {
    when (kind) {
        CatalogKind.Official -> {
            require(index.source == OfficialCatalog.SOURCE && index.fingerprint == OfficialCatalog.FINGERPRINT &&
                index.previousFingerprint == null && index.retiredKeys.isEmpty()) {
                "官方组件目录与应用内置的发布身份不符"
            }
            require(index.entries.all { it.id.startsWith(OfficialCatalog.PREFIX) }) {
                "官方组件目录包含非官方标识"
            }
        }
        CatalogKind.Community -> {
            require(!reserved(index.source) && index.entries.none { reserved(it.id) } &&
                index.fingerprint != OfficialCatalog.FINGERPRINT && OfficialCatalog.FINGERPRINT !in index.retiredKeys) {
                "社区目录不能使用官方组件的发布身份或保留标识"
            }
        }
    }
}

/** Namespace check only. Official installs also require a verified entry and archive signature. */
internal fun checkPackageKind(kind: CatalogKind?, pkg: PluginPackage) {
    if (kind == CatalogKind.Official) {
        require(pkg.source == OfficialCatalog.SOURCE && pkg.id.startsWith(OfficialCatalog.PREFIX)) {
            "组件来源或标识与官方目录不符"
        }
    } else {
        require(!reserved(pkg.source) && !reserved(pkg.id)) { "官方组件只能从官方目录安装" }
    }
}
