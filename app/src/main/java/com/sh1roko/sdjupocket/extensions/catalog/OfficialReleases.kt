package com.sh1roko.sdjupocket.extensions.catalog

import com.sh1roko.sdjupocket.core.network.Reply
import com.sh1roko.sdjupocket.core.network.Transport
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Discover once via latest. Package requests always start at the exact signed sequence. */
internal class OfficialReleases(private val transport: Transport) {
    companion object {
        private const val REPO = "https://github.com/sh1roko516/SDJUPocket-Components/releases"
        const val LATEST = "$REPO/latest/download/index.json"
        const val PREVIEW = "https://raw.githubusercontent.com/sh1roko516/SDJUPocket-Components/preview-v1/catalog/index.json"
        private const val FIRST_RELEASE = 3
        private const val BAD_REDIRECT = "官方发行地址不符合预期，请稍后重试或使用离线文件"
        private val tag = Regex("""${Regex.escape(REPO)}/download/catalog-([1-9][0-9]{0,9})/index\.json""")
        val ASSET_HOSTS = setOf("release-assets.githubusercontent.com", "objects.githubusercontent.com")
        // Numeric repository ID for sh1roko516/SDJUPocket-Components. No other GitHub assets.
        private val asset = Regex("""/github-production-release-asset/1516596032/[a-zA-Z0-9_-]{1,160}""")
    }

    class Index(val bytes: ByteArray, private val sequences: IntRange) {
        fun checkSequence(sequence: Int) = require(sequence in sequences) {
            "官方目录序号与发行版本不符，请重新检查更新"
        }
    }

    suspend fun index(): Index {
        val first = CatalogRemote.request(transport, LATEST.toHttpUrl(), null)
        // No GitHub release yet. Never fall back from a rejected signature, expired index,
        // failed tag/asset download, or any other error in an existing release.
        if (first.status == 404 && !first.redirect) {
            return Index(CatalogRemote.fetch(PREVIEW, null, transport), 1 until FIRST_RELEASE)
        }
        if (first.redirect) {
            val location = first.location()
            val match = tag.matchEntire(location)
            if (match != null) {
                val sequence = match.groupValues[1].toIntOrNull()
                require(sequence != null && sequence >= FIRST_RELEASE) { BAD_REDIRECT }
                val release = CatalogRemote.request(transport, location.toHttpUrl(), null)
                return Index(assetBytes(release, null), sequence..sequence)
            }
        }
        return Index(assetBytes(first, null), FIRST_RELEASE..Int.MAX_VALUE)
    }

    suspend fun download(sequence: Int, entry: CatalogEntry): ByteArray {
        require(sequence > 0) { "无效的官方目录序号" }
        if (sequence < FIRST_RELEASE) return CatalogRemote.fetch(PREVIEW, entry, transport)
        CatalogRemote.checkDownload(entry)
        val target = "$REPO/download/catalog-$sequence/" + entry.file
        return assetBytes(CatalogRemote.request(transport, target.toHttpUrl(), entry), entry)
    }

    private fun Reply.location(): String {
        require(status in listOf(301, 302, 303, 307, 308)) { BAD_REDIRECT }
        val raw = requireNotNull(headers.values("Location").singleOrNull()) { BAD_REDIRECT }
        require(raw.length in 1..8192 && raw.none { it.isISOControl() || it.isWhitespace() || it in "\\#" }) {
            BAD_REDIRECT
        }
        return if (raw.startsWith('/')) "https://github.com$raw" else raw
    }

    /** At most one terminal CDN hop. Neither the signed query nor a redirect is saved or forwarded. */
    private suspend fun assetBytes(reply: Reply, entry: CatalogEntry?): ByteArray {
        if (!reply.redirect) return CatalogRemote.body(reply, entry)
        val location = reply.location()
        val url = requireNotNull(location.toHttpUrlOrNull()) { BAD_REDIRECT }
        require(url.host in ASSET_HOSTS && asset.matches(url.encodedPath) &&
            location.substringBefore('?') == "https://" + url.host + url.encodedPath) { BAD_REDIRECT }
        return CatalogRemote.body(CatalogRemote.request(transport, url, entry), entry)
    }
}
