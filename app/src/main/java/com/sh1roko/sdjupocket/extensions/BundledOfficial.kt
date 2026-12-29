package com.sh1roko.sdjupocket.extensions

import android.content.Context
import com.sh1roko.sdjupocket.extensions.catalog.CatalogEntry
import com.sh1roko.sdjupocket.extensions.catalog.CatalogSnapshot
import com.sh1roko.sdjupocket.extensions.catalog.CatalogVerifier

/**
 * A fixed, signed recovery pair shipped inside the APK. Never read a URI or use an online
 * response here. The catalog validity window still applies to all network and document imports.
 */
internal class BundledOfficial private constructor(
    private val directoryBytes: ByteArray,
    private val archive: ByteArray,
    val index: CatalogSnapshot,
    val entry: CatalogEntry,
    val pkg: PluginPackage,
) {
    val bytes: ByteArray get() = archive.copyOf()

    internal fun seed(now: Long, prior: CatalogRecord?) = CatalogRecord(
        index, directoryBytes.copyOf(), now, prior?.channel ?: "stable",
        prior?.skipped.orEmpty().intersect(index.entries.map { it.skipKey }.toSet()),
        publisher = index.fingerprint,
    )

    /** A newer ledger, including an expired one, always takes precedence over the bundled copy. */
    fun restriction(state: PluginState): String? {
        val directory = state.directory(CatalogKind.Official)
        if (directory.catalogDamaged) return "官方目录已损坏，无法确认历史撤回。"
        if (ID in state.quarantined) return "安装记录已隔离，请先移除后重新安装。"
        val installed = state.plugins.find { it.pkg.id == ID }
        if (installed != null && (installed.catalogKind != CatalogKind.Official || installed.pkg.source != pkg.source)) {
            return "同名扩展来自其他来源，无法覆盖安装。"
        }
        val active = directory.catalog
        if (active != null) {
            if (active.sequence < index.sequence) {
                try {
                    index.requireSuccessorOf(active)
                } catch (_: IllegalArgumentException) {
                    return "内置目录与已保存的发布记录不一致。"
                }
            } else {
                if (active.sequence == index.sequence && active.contentHash != INDEX_HASH) {
                    return "内置目录与已保存的同序号目录不一致。"
                }
                val row = active.entries.find { it.id == ID && it.channel == entry.channel }
                if (active.fingerprint != index.fingerprint || active.source != pkg.source ||
                    row == null || row.status != "active" || row.author != entry.author ||
                    PluginCodec.version(row.version) < PluginCodec.version(VERSION) ||
                    active.entries.any { it.id == ID && it.version == VERSION && it.sha256 != SHA256 } ||
                    active.blocks(ID, VERSION)
                ) return "内置版已撤回、已下架或与当前目录不符，请检查更新。"
            }
        }
        if (installed?.pkg?.version == VERSION) return if (installed.pkg.sha256 == SHA256) {
            "已安装内置版本。"
        } else "已安装的同版本内容不一致。"
        return null
    }

    companion object {
        const val ID = "pocket.components.studyday"
        const val NAME = "课业速览"
        const val VERSION = "0.1.1"
        const val SHA256 = "8b80cd4d19d10f76306c58b9033379d2cb6ab94c9865b7dc7520b3faec4123e5"
        private const val INDEX_HASH = "2d05aa852391a18a27f043e45aef2739589c0156aae0b774e3499d7015f07972"
        private const val SEQUENCE = 2
        const val INDEX_PATH = "official-components/index.json"
        const val PACKAGE_PATH = "official-components/study-day-$VERSION.sdplugin"

        fun load(context: Context): BundledOfficial = verify(
            context.assets.open(INDEX_PATH).use(CatalogVerifier::read),
            context.assets.open(PACKAGE_PATH).use(PluginCodec::read),
        )

        // Keep past embedded catalog digests here when updating the APK recovery version.
        fun isEmbeddedIndex(snapshot: CatalogSnapshot) = snapshot.contentHash == INDEX_HASH

        internal fun verify(indexBytes: ByteArray, packageBytes: ByteArray): BundledOfficial {
            val raw = indexBytes.copyOf()
            val bytes = packageBytes.copyOf()
            require(CatalogVerifier.digest(raw) == INDEX_HASH && CatalogVerifier.digest(bytes) == SHA256) {
                "无法核对应用内置的官方组件。"
            }
            val index = CatalogVerifier.restore(raw, OfficialCatalog.FINGERPRINT, SEQUENCE)
            checkCatalogKind(CatalogKind.Official, index)
            val entry = index.entries.single { it.id == ID && it.channel == "stable" }
            val pkg = CatalogVerifier.verifyEmbeddedPackage(index, entry, bytes)
            require(pkg.version == VERSION && pkg.name == NAME && pkg.sha256 == SHA256)
            return BundledOfficial(raw, bytes, index, entry, pkg)
        }
    }
}
