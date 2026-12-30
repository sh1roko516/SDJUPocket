package com.sh1roko.sdjupocket.ui.screen

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.sh1roko.sdjupocket.extensions.BundledOfficial
import com.sh1roko.sdjupocket.extensions.CatalogKind
import com.sh1roko.sdjupocket.extensions.InstalledPlugin
import com.sh1roko.sdjupocket.extensions.PluginCodec
import com.sh1roko.sdjupocket.extensions.PluginExample
import com.sh1roko.sdjupocket.extensions.PluginPackage
import com.sh1roko.sdjupocket.extensions.PluginState
import com.sh1roko.sdjupocket.extensions.catalog.CatalogEntry
import com.sh1roko.sdjupocket.extensions.catalog.CatalogRemote
import com.sh1roko.sdjupocket.extensions.catalog.CatalogSnapshot
import com.sh1roko.sdjupocket.extensions.catalog.CatalogVerifier
import com.sh1roko.sdjupocket.extensions.checkCatalogKind
import com.sh1roko.sdjupocket.extensions.checkDirectoryBinding
import com.sh1roko.sdjupocket.ui.component.SettingsRow
import com.sh1roko.sdjupocket.ui.component.SettingsRowDivider
import com.sh1roko.sdjupocket.ui.component.SettingsSection
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Text

internal sealed interface PluginDocument {
    data object Local : PluginDocument
    data class Index(val kind: CatalogKind = CatalogKind.Community) : PluginDocument
    class Archive(val entry: CatalogEntry, val kind: CatalogKind = CatalogKind.Community) : PluginDocument
}

internal sealed interface PluginPage {
    data class Installed(val id: String) : PluginPage
    class Preview(
        val pkg: PluginPackage,
        val entry: CatalogEntry?,
        val example: PluginExample? = null,
        val kind: CatalogKind? = if (entry == null) null else CatalogKind.Community,
        val signed: Boolean = false,
        val bundle: BundledOfficial? = null,
    ) : PluginPage {
        init {
            require(entry == null || example == null)
            require((entry == null) == (kind == null))
            if (bundle != null) {
                require(kind == CatalogKind.Official && signed && pkg == bundle.pkg && entry == bundle.entry)
            }
        }

        fun matchesExample(current: InstalledPlugin?): Boolean =
            example != null && current != null && current.installKind == null && current.pkg.sha256 == pkg.sha256

        fun switchFrom(current: InstalledPlugin?) =
            current?.installKind?.takeIf { entry != null && kind?.canSwitchFrom(it) == true }

        fun blockedReason(current: InstalledPlugin?, quarantined: Boolean, fresh: Boolean): String? = when {
            quarantined -> "相同标识的安装记录已隔离。请先检查并移除隔离项。"
            entry != null && bundle == null && !fresh -> "目录已失效，请重新导入有效索引后再选择安装包。"
            current == null -> null
            example != null -> "已有同标识的安装记录。为保留原有授权和配置，示例不会覆盖它。"
            switchFrom(current) != null -> null
            current.installKind != kind -> "已通过「${current.installKind?.sourceTitle ?: "本地安装"}」安装。不同来源不能互相覆盖。"
            current.pkg.source != pkg.source -> "来源与已安装版本（${current.pkg.source}）不一致，无法升级。"
            current.pkg.sha256 == pkg.sha256 -> "此版本已安装，无需重复安装。"
            bundle == null && PluginCodec.version(pkg.version) <= PluginCodec.version(current.pkg.version) ->
                "请选择高于已安装版本 ${current.pkg.version} 的安装包。"
            else -> null
        }
    }
    class Import(
        val snapshot: CatalogSnapshot,
        val kind: CatalogKind = CatalogKind.Community,
        val indexUrl: String? = null,
    ) : PluginPage
}

// Never use file contents, a provider URI or a pending trust decision as a navigation key.
internal class PluginCandidate(val page: PluginPage, val bytes: ByteArray)

// Never reinterpret a download or a catalog pick as an ordinary file after cancellation or retry.
internal sealed interface PluginRead {
    class Picked(val document: PluginDocument, val uri: Uri) : PluginRead
    class Bundled(val example: PluginExample) : PluginRead
    data object OfficialBundle : PluginRead
    class Online(val document: PluginDocument, val indexUrl: String) : PluginRead
}

/** Null means an identical, still valid index. No import or confirmation is needed. */
internal suspend fun PluginRead.read(context: Context, state: PluginState): PluginCandidate? =
    withContext(Dispatchers.IO) {
        when (val job = this@read) {
            is PluginRead.Bundled -> {
                val bytes = context.assets.open(job.example.path).use(PluginCodec::read)
                val pkg = job.example.preview(bytes)
                PluginCandidate(PluginPage.Preview(pkg, null, job.example), bytes)
            }
            PluginRead.OfficialBundle -> {
                val bundle = BundledOfficial.load(context)
                // Check this account's retained revocations even when the online index has expired.
                bundle.restriction(state)?.let { throw IllegalArgumentException(it) }
                val preview = PluginPage.Preview(
                    bundle.pkg, bundle.entry, kind = CatalogKind.Official, signed = true, bundle = bundle,
                )
                PluginCandidate(preview, bundle.bytes)
            }
            is PluginRead.Picked -> previewDocument(
                job.document, state, readPluginDocument(context.contentResolver, job.uri, job.document),
            )
            is PluginRead.Online -> job.fetch(state)
        }
    }

private suspend fun PluginRead.Online.fetch(state: PluginState): PluginCandidate? {
    val url = CatalogRemote.validateIndexUrl(indexUrl)
    val kind = when (val doc = document) {
        is PluginDocument.Index -> doc.kind
        is PluginDocument.Archive -> doc.kind
        PluginDocument.Local -> error("Local files cannot initiate downloads")
    }
    val directory = state.directory(kind)
    val bound = if (kind == CatalogKind.Official) CatalogRemote.OFFICIAL_INDEX else directory.indexUrl
    require(!directory.catalogDamaged && (bound == url || bound == null && directory.catalog == null)) {
        "来源已变化，请重新打开目录。"
    }
    val bytes = when (val doc = document) {
        is PluginDocument.Index -> if (kind == CatalogKind.Official) CatalogRemote.officialIndex()
            else CatalogRemote.index(url)
        is PluginDocument.Archive -> {
            val index = requireNotNull(directory.catalog) { "请先获取目录。" }
            require(index.isFresh() && doc.entry in index.entries && doc.entry.channel == directory.channel &&
                doc.entry.installable && !index.blocks(doc.entry.id, doc.entry.version)) { "版本不可用，请先更新目录。" }
            if (kind == CatalogKind.Official) CatalogRemote.officialDownload(index, doc.entry)
            else CatalogRemote.download(url, doc.entry)
        }
        PluginDocument.Local -> error("Unexpected local file")
    }
    return previewDocument(document, state, bytes, url.takeIf { kind.isCommunity })
}

private fun readPluginDocument(
    resolver: ContentResolver,
    uri: Uri,
    document: PluginDocument,
): ByteArray {
    require(uri.scheme == ContentResolver.SCHEME_CONTENT) { "请通过系统文件选择器打开文件。" }
    return try {
        resolver.openInputStream(uri)?.use {
            if (document is PluginDocument.Index) CatalogVerifier.read(it) else PluginCodec.read(it)
        }
    } catch (_: IllegalArgumentException) {
        // A document provider can include its URI or local path in an exception.
        null
    } ?: throw IllegalArgumentException(
        if (document is PluginDocument.Index) "无法读取索引，请检查文件可用且未超过 256 KiB。"
        else "无法读取安装包，请检查文件可用且未超过 4 MiB。",
    )
}

/** Picked files and downloads share the exact same parser, checks and confirmation flow. */
internal fun previewDocument(
    document: PluginDocument,
    state: PluginState,
    bytes: ByteArray,
    indexUrl: String? = null,
): PluginCandidate? {
    val preview = when (document) {
        PluginDocument.Local -> PluginPage.Preview(PluginCodec.parse(bytes), null)
        is PluginDocument.Index -> {
            val directory = state.directory(document.kind)
            require(!directory.catalogDamaged) { "保存的${document.kind.title}目录无法验证，不能重新绑定来源。" }
            val unchanged = directory.matchesIndex(bytes)
            val catalog = CatalogVerifier.verify(
                bytes, directory.catalog.takeUnless { unchanged }, allowUnsigned = document.kind.isCommunity,
            )
            checkCatalogKind(document.kind, catalog)
            val source = directory.checkIndexUrl(document.kind, catalog, indexUrl)
            state.checkDirectoryBinding(document.kind, catalog, source)
            if (unchanged) return null
            PluginPage.Import(catalog, document.kind, source)
        }
        is PluginDocument.Archive -> {
            val directory = state.directory(document.kind)
            val catalog = requireNotNull(directory.catalog) { "目录已变化，请重新选择安装包。" }
            require(!directory.catalogDamaged && document.entry.channel == directory.channel) { "请重新选择目录和更新渠道。" }
            val pkg = CatalogVerifier.verifyPackage(catalog, document.entry, bytes)
            PluginPage.Preview(pkg, document.entry, kind = document.kind, signed = catalog.signed)
        }
    }
    return PluginCandidate(preview, bytes)
}

private val dateTime = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

internal fun catalogTime(millis: Long): String =
    dateTime.format(Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()))

@Composable
internal fun CatalogIdentity(snapshot: CatalogSnapshot, kind: CatalogKind = CatalogKind.Community) {
    SettingsRow("${kind.sourceTitle} · ${snapshot.source}", subtitle = "序号 ${snapshot.sequence} · ${snapshot.entries.size} 条发布记录")
    SettingsRowDivider()
    if (snapshot.signed) {
        SelectionContainer { SettingsRow("公钥指纹 · SHA-256", subtitle = snapshot.fingerprint) }
    } else {
        SettingsRow("社区自发布 · 未签名", subtitle = "仅检查安装包是否与索引一致，无法验证发布者身份。")
    }
    SettingsRowDivider()
    SettingsRow(
        "有效期 · 设备当地时间",
        subtitle = "签发于 ${catalogTime(snapshot.issuedAtMillis)}\n到期于 ${catalogTime(snapshot.expiresAtMillis)}",
    )
    SettingsRowDivider()
    SelectionContainer { SettingsRow("维护与反馈", subtitle = snapshot.contact) }
    SettingsRowDivider()
    SettingsRow("来源提供的审核说明", subtitle = snapshot.review)
}

@Composable
internal fun CatalogImportPreview(
    snapshot: CatalogSnapshot,
    state: PluginState,
    fresh: Boolean,
    interactive: Boolean,
    kind: CatalogKind = CatalogKind.Community,
    indexUrl: String? = null,
    confirm: (title: String, message: String, action: String) -> Unit,
) {
    val previous = state.directory(kind).catalog
    val official = kind == CatalogKind.Official
    val rotating = snapshot.signed && previous != null && previous.fingerprint != snapshot.fingerprint
    val installed = state.plugins.filter { it.installKind == kind }
    val blocked = installed.filter { !it.blocked && snapshot.blocks(it.pkg.id, it.pkg.version) }
    val lostRollbacks = installed.filter { plugin ->
        plugin.canRollback && plugin.rollbackVersion?.let { snapshot.blocks(plugin.pkg.id, it) } == true
    }
    val action = when {
        official && previous == null -> "导入官方目录"
        previous == null && !snapshot.signed -> "导入社区目录"
        previous == null -> "信任并导入"
        rotating -> "更换密钥"
        else -> "更新目录"
    }
    val notice = when {
        official -> "来源与口袋电机内置的官方公钥匹配。只更新官方组件目录，安装和升级仍需逐个确认。"
        !snapshot.signed -> "目录未经签名，名称与审核说明由发布者自行填写。请核对来源，只有确认可信时才继续。"
        previous == null -> "请通过独立可信渠道核对完整指纹。签名有效不能证明作者身份。确认后，这个目录只接受该来源的签名更新。"
        rotating -> "原密钥已签名授权轮换。请独立核对新指纹，确认后旧密钥将失效。"
        else -> "已用当前信任的密钥验签。目录更新不会自动安装或升级插件。"
    }
    val identity = when {
        official -> "已验证官方签名"
        snapshot.signed -> "已验签，请核对来源"
        else -> "未签名"
    }
    SettingsSection("${kind.sourceTitle} · $identity") {
        SettingsRow("核对来源", subtitle = notice)
        if (indexUrl != null) {
            SettingsRowDivider()
            SelectionContainer { SettingsRow("在线目录地址", subtitle = indexUrl) }
        }
        if (rotating) {
            SettingsRowDivider()
            SelectionContainer { SettingsRow("原公钥指纹 · SHA-256", subtitle = previous.fingerprint) }
        }
        SettingsRowDivider()
        CatalogIdentity(snapshot, kind)
    }
    if (blocked.isNotEmpty()) {
        SettingsSection("安全撤回 · ${blocked.size} 个${kind.itemName}将隔离") {
            blocked.forEach {
                SettingsRow(it.pkg.name, subtitle = "${it.pkg.id} · ${it.pkg.version}\n将无法运行或读取数据。请在详情中检查可用的安全版本。")
            }
        }
    }
    if (lostRollbacks.isNotEmpty()) {
        SettingsSection("以下历史版本将无法回滚") {
            lostRollbacks.forEach {
                SettingsRow(it.pkg.name, subtitle = "${it.pkg.id} · ${it.rollbackVersion}")
            }
        }
    }
    CatalogDiff(snapshot, previous, kind, state)
    SettingsSection("导入到当前账号") {
        if (!fresh) {
            SettingsRow("目录已失效", subtitle = "请检查系统时间，或返回并选择有效期内的索引。")
        } else {
            SettingsRow("仅导入索引", subtitle = "安装包需另行选择或下载。普通下架不影响已安装版本，安全撤回会立即生效。")
            Button(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                enabled = interactive,
                onClick = {
                    val effect = buildString {
                        if (blocked.isNotEmpty()) append("\n\n${blocked.size} 个已安装${kind.itemName}将立即隔离。")
                        if (lostRollbacks.isNotEmpty()) append("\n${lostRollbacks.size} 个历史版本将无法回滚。")
                    }
                    confirm(
                        "${action}？",
                        "${kind.sourceTitle} · ${snapshot.source} · 序号 ${snapshot.sequence}\n\n" +
                            (if (snapshot.signed) "公钥 SHA-256\n${snapshot.fingerprint}" else indexUrl ?: "本地文件") +
                            "\n\n$notice$effect",
                        action,
                    )
                },
            ) { Text(action) }
        }
    }
}
