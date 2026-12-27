package com.sh1roko.sdjupocket.ui.screen

import android.content.ContentResolver
import android.net.Uri
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.sh1roko.sdjupocket.extensions.PluginCodec
import com.sh1roko.sdjupocket.extensions.PluginPackage
import com.sh1roko.sdjupocket.extensions.PluginState
import com.sh1roko.sdjupocket.extensions.catalog.CatalogEntry
import com.sh1roko.sdjupocket.extensions.catalog.CatalogSnapshot
import com.sh1roko.sdjupocket.extensions.catalog.CatalogVerifier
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
    data object Index : PluginDocument
    class Signed(val entry: CatalogEntry) : PluginDocument
}

internal sealed interface PluginPage {
    data class Installed(val id: String) : PluginPage
    class Preview(val pkg: PluginPackage, val entry: CatalogEntry?) : PluginPage
    class Import(val snapshot: CatalogSnapshot) : PluginPage
}

// Never use file contents, a provider URI or a pending trust decision as a navigation key.
internal class PluginCandidate(val page: PluginPage, val bytes: ByteArray)

internal suspend fun readPluginDocument(
    resolver: ContentResolver,
    uri: Uri,
    document: PluginDocument,
    state: PluginState,
): PluginCandidate = withContext(Dispatchers.IO) {
    require(uri.scheme == ContentResolver.SCHEME_CONTENT) { "请通过系统文件选择器打开文件。" }
    val bytes = try {
        resolver.openInputStream(uri)?.use {
            if (document == PluginDocument.Index) CatalogVerifier.read(it) else PluginCodec.read(it)
        }
    } catch (_: IllegalArgumentException) {
        // A document provider can include its URI or local path in an exception.
        null
    } ?: throw IllegalArgumentException(
        if (document == PluginDocument.Index) "无法读取索引，请检查文件可用且未超过 256 KiB。"
        else "无法读取插件包，请检查文件可用且未超过 4 MiB。",
    )
    val preview = when (document) {
        PluginDocument.Local -> PluginPage.Preview(PluginCodec.parse(bytes), null)
        PluginDocument.Index -> {
            require(!state.catalogDamaged) { "保存的目录无法验证，不能重新绑定来源。" }
            PluginPage.Import(CatalogVerifier.verify(bytes, state.catalog))
        }
        is PluginDocument.Signed -> {
            val catalog = requireNotNull(state.catalog) { "目录已变化，请重新选择插件。" }
            val pkg = CatalogVerifier.verifyPackage(catalog, document.entry, bytes)
            PluginPage.Preview(pkg, document.entry)
        }
    }
    PluginCandidate(preview, bytes)
}

private val dateTime = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

internal fun catalogTime(millis: Long): String =
    dateTime.format(Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()))

@Composable
internal fun CatalogIdentity(snapshot: CatalogSnapshot) {
    SettingsRow("第三方目录 · ${snapshot.source}", subtitle = "序号 ${snapshot.sequence} · ${snapshot.entries.size} 个版本")
    SettingsRowDivider()
    SelectionContainer { SettingsRow("公钥指纹 · SHA-256", subtitle = snapshot.fingerprint) }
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
    confirm: (title: String, message: String, action: String) -> Unit,
) {
    val previous = state.catalog
    val rotating = previous != null && previous.fingerprint != snapshot.fingerprint
    val blocked = state.plugins.filter {
        it.channel != null && !it.blocked && snapshot.blocks(it.pkg.id, it.pkg.version)
    }
    val action = when {
        previous == null -> "信任并导入"
        rotating -> "更换密钥"
        else -> "更新目录"
    }
    val notice = when {
        previous == null -> "请通过独立可信渠道核对完整指纹。签名有效不能证明作者身份。确认后，当前账号的目录只接受该来源的签名更新。"
        rotating -> "原密钥已签名授权轮换。请独立核对新指纹，确认后旧密钥将失效。"
        else -> "已用当前信任的密钥验签。目录更新不会自动安装或升级插件。"
    }
    SettingsSection("签名已验证 · 非官方来源") {
        SettingsRow("核对来源", subtitle = notice)
        if (rotating) {
            SettingsRowDivider()
            SelectionContainer { SettingsRow("原公钥指纹 · SHA-256", subtitle = previous.fingerprint) }
        }
        SettingsRowDivider()
        CatalogIdentity(snapshot)
    }
    if (blocked.isNotEmpty()) {
        SettingsSection("安全撤回 · ${blocked.size} 个插件将停用") {
            blocked.forEach {
                SettingsRow(it.pkg.id, subtitle = "${it.pkg.version} 将无法运行或读取数据。请升级或回滚到安全版本。")
            }
        }
    }
    SettingsSection("导入到当前账号") {
        if (!fresh) {
            SettingsRow("目录已失效", subtitle = "请检查系统时间，或返回并选择有效期内的索引。")
        } else {
            SettingsRow("仅导入索引", subtitle = "包文件须另行选择和验证。普通下架不影响已安装版本，安全撤回会立即生效。")
            Button(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                enabled = interactive,
                onClick = {
                    val effect = if (blocked.isEmpty()) "" else "\n\n${blocked.size} 个已安装插件将立即停用。"
                    confirm(
                        "${action}？",
                        "第三方来源 ${snapshot.source} · 序号 ${snapshot.sequence}\n\n" +
                            "公钥 SHA-256\n${snapshot.fingerprint}\n\n$notice$effect",
                        action,
                    )
                },
            ) { Text(action) }
        }
    }
}
