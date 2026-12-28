package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.sh1roko.sdjupocket.extensions.PluginChange
import com.sh1roko.sdjupocket.extensions.PluginCodec
import com.sh1roko.sdjupocket.extensions.PluginState
import com.sh1roko.sdjupocket.extensions.catalog.CatalogEntry
import com.sh1roko.sdjupocket.ui.component.SegmentedTextSwitch
import com.sh1roko.sdjupocket.ui.component.SettingChoiceRow
import com.sh1roko.sdjupocket.ui.component.SettingNavRow
import com.sh1roko.sdjupocket.ui.component.SettingSwitchRow
import com.sh1roko.sdjupocket.ui.component.SettingsReveal
import com.sh1roko.sdjupocket.ui.component.SettingsRow
import com.sh1roko.sdjupocket.ui.component.SettingsRowDivider
import com.sh1roko.sdjupocket.ui.component.SettingsSection
import com.sh1roko.sdjupocket.ui.component.TopBarAction
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField

internal fun channelName(channel: String) = if (channel == "stable") "稳定版" else "预览版"

private const val STALE = "仅供查看。请检查设备时间或导入有效的新索引。既有安全撤回仍生效。"
private const val DAMAGED = "无法确认已保存的来源和历史撤回，目录插件已隔离。仍可管理已安装插件和手动导入独立文件。"

private class Listing(val entry: CatalogEntry, state: PluginState) {
    val installed = state.plugins.find { it.pkg.id == entry.id }
    val restriction = when {
        entry.status == "revoked" -> "安全撤回" to entry.reason
        entry.status == "delisted" -> "普通下架" to "停止分发，已安装的安全版本可继续使用。\n${entry.reason}"
        !entry.compatible -> "不兼容" to "当前宿主支持 API 1 至 ${PluginCodec.API}，请核对插件的版本范围、依赖和权限。"
        entry.id in state.quarantined -> "已隔离" to "请先在插件管理中移除标识相同的损坏插件。"
        installed == null -> null
        installed.channel == null -> "手动安装" to "目录版本不能覆盖手动安装的插件。"
        installed.pkg.source != entry.source -> "来源冲突" to "无法更换已安装插件的来源。"
        installed.pkg.version == entry.version -> "已安装" to "此版本已安装。"
        PluginCodec.version(installed.pkg.version) > PluginCodec.version(entry.version) ->
            "本机版本较新" to "不能降级安装，请在插件详情中查看回滚选项。"
        else -> null
    }
    val upgrade = installed != null && restriction == null
    val skipped = upgrade && state.isSkipped(entry)
    val label = when {
        restriction != null -> restriction.first
        skipped -> "已跳过"
        upgrade -> "可升级"
        else -> "未安装"
    }
}

private fun PluginState.listings() = catalog?.entries.orEmpty()
    .filter { it.channel == channel }
    .map { Listing(it, this) }

@Composable
internal fun CatalogSummary(
    state: PluginState,
    fresh: Boolean,
    reading: Boolean,
    interactive: Boolean,
    pick: (PluginDocument) -> Unit,
    onBrowse: () -> Unit,
    request: (PluginPrompt) -> Unit,
) {
    val snapshot = state.catalog
    SettingsSection("第三方离线目录") {
        when {
            state.catalogDamaged -> SettingsRow("目录无法验证", subtitle = DAMAGED)
            snapshot != null -> {
                val updates = state.listings().count { it.upgrade && !it.skipped }
                val status = if (fresh) "$updates 个更新" else "已失效"
                val info = if (fresh) "有效至 ${catalogTime(snapshot.expiresAtMillis)}" else STALE
                SettingNavRow(
                    "浏览目录 · ${channelName(state.channel)}", "${snapshot.source}\n$info", status, onClick = onBrowse,
                )
            }
            reading -> CheckingDocument()
            else -> SettingNavRow("导入签名索引", "先核对第三方来源和公钥指纹，再选择插件包。全程离线，不会自动更新。") {
                if (interactive) pick(PluginDocument.Index)
            }
        }
        if (snapshot != null || state.catalogDamaged) {
            SettingsRowDivider()
            val clearable = state.quarantined.isEmpty() && state.plugins.none { it.channel != null }
            if (!clearable) {
                SettingsRow("更换目录", subtitle = "请先移除目录安装的插件和已隔离的插件，再解除绑定。")
            } else {
                SettingNavRow("解除目录绑定", "忘记当前来源和更新记录，手动安装的插件不受影响。") {
                    if (interactive) request(PluginPrompt(
                        "解除绑定并忘记来源？",
                        "本机将清除公钥指纹、目录序号、历史撤回和跳过记录。再次导入时请从可信渠道获取最新索引并重新核对指纹。",
                        "解除绑定", PluginChange.ForgetCatalog,
                    ))
                }
            }
        }
    }
}

@Composable
private fun CheckingDocument() {
    SettingsRow("正在检查文件和签名…", modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
}

@Composable
internal fun CatalogBrowser(
    state: PluginState,
    fresh: Boolean,
    reading: Boolean,
    interactive: Boolean,
    pick: (PluginDocument) -> Unit,
    request: (PluginPrompt) -> Unit,
) {
    val snapshot = state.catalog
    if (snapshot == null) {
        SettingsSection("目录不可用") {
            SettingsRow(if (state.catalogDamaged) DAMAGED else "请返回插件管理并导入目录。")
        }
        return
    }
    var showIdentity by remember(snapshot) { mutableStateOf(false) }
    SettingsSection("离线索引 · ${snapshot.source}") {
        val imported = state.catalogImportedAtMillis?.let { "导入于 ${catalogTime(it)}\n" }.orEmpty()
        val expiry = if (fresh) "有效至 ${catalogTime(snapshot.expiresAtMillis)}" else "索引已失效。$STALE"
        SettingNavRow("来源与审核信息", "$imported$expiry", if (showIdentity) "收起" else "查看") {
            showIdentity = !showIdentity
        }
        SettingsReveal(showIdentity) { CatalogIdentity(snapshot) }
        SettingsRowDivider()
        if (reading) CheckingDocument() else SettingNavRow("更新签名索引", "从文件选择同一来源的新索引。") {
            if (interactive) pick(PluginDocument.Index)
        }
    }
    val listings = remember(state) { state.listings().sortedByDescending { it.upgrade } }
    val categories = remember(listings) { listings.map { it.entry.category }.distinct().sorted() }
    var query by remember { mutableStateOf(TextFieldValue()) }
    var category by remember(snapshot, state.channel) { mutableStateOf<String?>(null) }
    var showCategories by remember(snapshot, state.channel) { mutableStateOf(false) }
    var compatible by remember { mutableStateOf(false) }
    var expanded by remember(snapshot, state.channel) { mutableStateOf<String?>(null) }
    SettingsSection("更新渠道与筛选") {
        SegmentedTextSwitch(
            options = listOf("稳定版", "预览版"),
            selectedIndex = if (state.channel == "stable") 0 else 1,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            equalWidth = true,
            enabled = interactive,
            onSelect = { index ->
                val channel = if (index == 0) "stable" else "preview"
                if (channel != state.channel) {
                    val notice = if (index == 1) "预览版可能不稳定。" else ""
                    request(PluginPrompt(
                        "切换到${channelName(channel)}？",
                        "${notice}这只会切换当前账号的目录和更新提示。已安装的插件不会自动升级或降级。",
                        "切换", PluginChange.SelectChannel(channel),
                    ))
                }
            },
        )
        TextField(
            value = query, onValueChange = { if (it.text.length <= 128) query = it },
            label = "搜索插件名、标识或作者", useLabelAsPlaceholder = true,
            singleLine = true, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        )
        if (categories.isNotEmpty()) {
            SettingNavRow("分类", value = category ?: "全部分类") { showCategories = !showCategories }
            SettingsReveal(showCategories) {
                SettingChoiceRow("全部分类", category == null, onClick = {
                    category = null
                    showCategories = false
                })
                categories.forEach { option ->
                    SettingChoiceRow(option, category == option, onClick = {
                        category = option
                        showCategories = false
                    })
                }
            }
            SettingsRowDivider()
        }
        SettingSwitchRow("只看兼容版本", checked = compatible, onCheckedChange = { compatible = it })
    }
    val search = query.text.trim()
    val results = listings.filter { item ->
        val entry = item.entry
        (!compatible || entry.compatible) && (category == null || category == entry.category) &&
            (search.isEmpty() || listOf(entry.name, entry.id, entry.author).any { it.contains(search, ignoreCase = true) })
    }
    SettingsSection("${channelName(state.channel)} · ${results.size} 个插件") {
        if (results.isEmpty()) {
            SettingsRow(if (listings.isEmpty()) "当前渠道暂无插件" else "没有匹配的插件，请调整搜索或筛选条件。")
        }
        results.forEachIndexed { index, item ->
            if (index > 0) SettingsRowDivider()
            val entry = item.entry
            key(entry.id, entry.channel) {
                val open = expanded == entry.id
                SettingNavRow(
                    entry.name, "${entry.category} · ${entry.author} · ${entry.version}\n${entry.id}",
                    if (!fresh && item.restriction == null) "仅供查看" else item.label,
                ) { expanded = if (open) null else entry.id }
                SettingsReveal(open) {
                    CatalogRelease(item, fresh, interactive, pick, request)
                }
            }
        }
    }
}

@Composable
private fun CatalogRelease(
    item: Listing,
    fresh: Boolean,
    interactive: Boolean,
    pick: (PluginDocument) -> Unit,
    request: (PluginPrompt) -> Unit,
) {
    val entry = item.entry
    val old = item.installed?.pkg
    val status = item.restriction
    if (status != null) SettingsRow(status.first, subtitle = status.second)
    if (item.upgrade && old != null) {
        val added = entry.permissions - old.permissions
        val access = if (added.isEmpty()) "没有新增权限。"
        else "新增权限：${added.joinToString("、", transform = ::permissionName)}。"
        SettingsRow("${old.version} → ${entry.version}", subtitle = "${access}升级会停用插件并清除授权。")
    }
    val permissions = entry.permissions.joinToString("、", transform = ::permissionName).ifEmpty { "无" }
    SettingsRow("声明权限 · $permissions", subtitle = "作者说明的数据用途\n${entry.dataUse}")
    SettingsRow("更新于 ${catalogTime(entry.updatedAtMillis)}", subtitle = entry.changes)
    SettingsRow("宿主 API ${entry.apiMin}–${entry.apiMax}", subtitle = "最低安全版本 ${entry.minSafeVersion}")
    if (entry.revokedVersions.isNotEmpty()) {
        SettingsRow("已安全撤回", subtitle = entry.revokedVersions.joinToString("、"))
    }
    SelectionContainer {
        SettingsRow("${entry.file} · ${entry.size} 字节", subtitle = "SHA-256\n${entry.sha256}")
    }
    if (item.upgrade) {
        val action = if (item.skipped) "恢复提醒" else "跳过此版"
        SettingsRow("更新提醒", subtitle = "仅影响当前渠道的此版本，仍可手动升级。", trailing = {
            TopBarAction(action, enabled = interactive) {
                request(PluginPrompt(
                    "$action？", "${entry.id} · ${channelName(entry.channel)} · ${entry.version}\n已安装的版本保持不变。",
                    action, PluginChange.SkipVersion(entry, !item.skipped),
                ))
            }
        })
    }
    if (status == null) {
        if (!fresh) SettingsRow("索引已失效", subtitle = STALE)
        else Button(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            enabled = interactive,
            onClick = { pick(PluginDocument.Signed(entry)) },
        ) { Text(if (item.upgrade) "选择升级包并验证" else "选择安装包并验证") }
    }
}
