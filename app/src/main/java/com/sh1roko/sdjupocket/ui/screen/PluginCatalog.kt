package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.sh1roko.sdjupocket.extensions.CatalogKind
import com.sh1roko.sdjupocket.extensions.InstalledPlugin
import com.sh1roko.sdjupocket.extensions.PluginChange
import com.sh1roko.sdjupocket.extensions.PluginCodec
import com.sh1roko.sdjupocket.extensions.PluginState
import com.sh1roko.sdjupocket.extensions.catalog.CatalogEntry
import com.sh1roko.sdjupocket.extensions.catalog.CatalogRemote
import com.sh1roko.sdjupocket.ui.component.LoadingHint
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

internal val CatalogKind.title get() = when (this) {
    CatalogKind.Official -> "官方组件"
    CatalogKind.Community -> "社区插件"
}

internal val CatalogKind.itemName get() = if (this == CatalogKind.Official) "组件" else "插件"

internal fun CatalogKind.verificationLabel(signed: Boolean) = when {
    !signed -> "未签名 · 请自行核对来源"
    this == CatalogKind.Official -> "已验证官方签名"
    else -> "已验证社区签名"
}

// Older signed installs had a channel but no explicit directory. Never infer official status from package labels.
internal val InstalledPlugin.installKind get() = catalogKind ?: channel?.let { CatalogKind.Community }
internal val InstalledPlugin.originLabel get() = installKind?.title ?: "本地安装"

private const val STALE = "仅供查看。请检查设备时间或更新索引。既有安全撤回仍生效。"
private const val DAMAGED = "无法确认已保存的来源和历史撤回。该目录下的安装项已隔离，其他来源不受影响。"

private class Listing(val entry: CatalogEntry, val kind: CatalogKind, state: PluginState) {
    val installed = state.plugins.find { it.pkg.id == entry.id }
    val restriction = when {
        entry.status == "revoked" -> "安全撤回" to entry.reason
        entry.status == "delisted" -> "普通下架" to "停止分发，已安装的安全版本可继续使用。\n${entry.reason}"
        !entry.compatible -> "不兼容" to "当前宿主支持 API 1 至 ${PluginCodec.API}，请核对版本范围、依赖和权限。"
        entry.id in state.quarantined -> "已隔离" to "请先检查并移除标识相同的损坏记录。"
        installed == null -> null
        installed.installKind == null -> "本地安装" to "目录版本不能覆盖本地安装的插件。"
        installed.installKind != kind || installed.pkg.source != entry.source ->
            "来源冲突" to "安装来源不同，无法覆盖已安装的版本。"
        installed.blocked && installed.pkg.version == entry.version -> "已隔离" to "请在详情中检查隔离原因和恢复方式。"
        installed.pkg.version == entry.version -> "已安装" to "此版本已安装。"
        PluginCodec.version(installed.pkg.version) > PluginCodec.version(entry.version) ->
            "本机版本较新" to "不能降级安装，请在${kind.itemName}详情中查看回滚选项。"
        else -> null
    }
    val upgrade = installed != null && restriction == null
    val skipped = upgrade && state.directory(kind).isSkipped(entry)
    val label = when {
        restriction != null -> restriction.first
        skipped -> "已跳过"
        upgrade -> "可升级"
        else -> "未安装"
    }
}

private fun PluginState.listings(kind: CatalogKind): List<Listing> {
    val directory = directory(kind)
    return directory.catalog?.entries.orEmpty().filter { it.channel == directory.channel }
        .map { Listing(it, kind, this) }
}

private fun PluginState.listingFor(plugin: InstalledPlugin): Listing? {
    val kind = plugin.installKind ?: return null
    val directory = directory(kind)
    if (directory.catalogDamaged) return null
    val entry = directory.catalog?.entries?.find { it.channel == directory.channel && it.id == plugin.pkg.id }
    return entry?.let { Listing(it, kind, this) }
}

/** Callers also check freshness using the shared screen clock. */
internal fun PluginState.updateFor(plugin: InstalledPlugin): CatalogEntry? =
    listingFor(plugin)?.takeIf { it.upgrade && !it.skipped }?.entry

@Composable
internal fun InstalledCatalogRelease(
    plugin: InstalledPlugin,
    state: PluginState,
    fresh: Boolean,
    interactive: Boolean,
    request: (PluginPrompt) -> Unit,
    onBrowse: ((CatalogKind) -> Unit)?,
) {
    val kind = plugin.installKind ?: return
    val directory = state.directory(kind)
    if (directory.catalogDamaged || directory.catalog == null) return
    val listing = state.listingFor(plugin)
    val channel = channelName(directory.channel)
    val status = when {
        !fresh -> "索引已失效，请到目录更新。"
        listing == null -> "此渠道暂无发布记录。"
        listing.upgrade -> "${plugin.pkg.version} → ${listing.entry.version} · ${listing.label}\n${listing.entry.changes}"
        else -> "${listing.label} · ${listing.entry.version}"
    }
    val title = "更新渠道 · $channel"
    if (onBrowse == null) {
        SettingsRow(title, subtitle = "$status\n可从「扩展管理」查看目录。")
    } else {
        SettingNavRow(title, status, "目录") { if (interactive) onBrowse(kind) }
    }
    if (fresh && listing?.upgrade == true) {
        SettingsRowDivider()
        UpdateReminder(listing, interactive, request)
    }
    SettingsRowDivider()
}

@Composable
internal fun CatalogSummary(
    state: PluginState,
    fresh: Boolean,
    reading: Boolean,
    interactive: Boolean,
    pick: (PluginDocument) -> Unit,
    onBrowse: () -> Unit,
    request: (PluginPrompt) -> Unit,
    kind: CatalogKind = CatalogKind.Community,
    onOnline: (PluginDocument, String) -> Unit,
) {
    val directory = state.directory(kind)
    val snapshot = directory.catalog
    SettingsSection("${kind.title}目录") {
        when {
            directory.catalogDamaged -> SettingsRow(
                "目录无法验证",
                subtitle = if (kind == CatalogKind.Official) "${DAMAGED}请重新启动应用，尝试从同版副本恢复。仍不可用时请向项目维护者反馈。" else DAMAGED,
            )
            snapshot != null -> {
                val updates = remember(state, kind) { state.listings(kind).count { it.upgrade && !it.skipped } }
                val status = when {
                    !fresh -> "已失效"
                    updates > 0 -> "$updates 个更新"
                    else -> "查看"
                }
                val info = if (fresh) "有效至 ${catalogTime(snapshot.expiresAtMillis)}" else STALE
                val source = kind.verificationLabel(snapshot.signed)
                SettingNavRow(
                    "浏览目录 · ${channelName(directory.channel)}", "$source · ${snapshot.source}\n$info", status,
                    onClick = { if (interactive) onBrowse() },
                )
            }
            reading -> CheckingDocument()
            else -> {
                val document = PluginDocument.Index(kind)
                when (kind) {
                    CatalogKind.Official -> SettingNavRow(
                        "在线获取目录", "从 GitHub Releases 检查更新。首次发布前可使用旧预览目录。",
                    ) {
                        if (interactive) onOnline(document, CatalogRemote.OFFICIAL_INDEX)
                    }
                    CatalogKind.Community -> CommunityCatalogAddress(interactive) { onOnline(document, it) }
                }
                SettingsRowDivider()
                val hint = if (kind == CatalogKind.Official) "选择带官方签名的索引文件。"
                    else "支持签名与未签名目录。离线导入后需手动选择插件包和更新索引。"
                SettingNavRow("从文件导入索引", hint) {
                    if (interactive) pick(document)
                }
            }
        }
        if (kind == CatalogKind.Community && (snapshot != null || directory.catalogDamaged)) {
            SettingsRowDivider()
            val clearable = state.quarantined.isEmpty() && state.plugins.none { it.installKind == kind }
            if (!clearable) {
                SettingsRow("更换社区来源", subtitle = "请先移除本目录安装的插件和来源无法确认的隔离项，再解除绑定。")
            } else {
                SettingNavRow("解除社区目录绑定", "忘记社区来源和更新记录。官方组件和本地安装不受影响。") {
                    if (interactive) request(PluginPrompt(
                        "解除社区目录绑定？",
                        "本机将清除该社区来源的绑定信息、目录序号、历史撤回和跳过记录。再次导入时请从可信渠道获取最新索引并核对来源。",
                        "解除绑定", PluginChange.ForgetDirectory(kind),
                    ))
                }
            }
        }
    }
}

@Composable
private fun CommunityCatalogAddress(interactive: Boolean, fetch: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    SettingsRow(
        "添加在线目录",
        subtitle = "输入维护者提供的 HTTPS 索引地址。社区插件与官方组件使用同一套权限。",
        trailing = { ExpandLabel(expanded) },
        onClick = { if (interactive) expanded = !expanded },
    )
    SettingsReveal(expanded) {
        val focus = LocalFocusManager.current
        // Discard an unconfirmed address when leaving this editor. Never put it in saved state.
        var address by remember { mutableStateOf("") }
        var error by remember { mutableStateOf<String?>(null) }
        fun submit() {
            if (!interactive || !expanded || address.isBlank() || error != null) return
            val url = try {
                CatalogRemote.validateIndexUrl(address.trim())
            } catch (failure: IllegalArgumentException) {
                error = failure.message ?: "请填写完整的 HTTPS 索引地址。"
                return
            }
            focus.clearFocus()
            fetch(url)
        }
        TextField(
            value = address,
            onValueChange = {
                if (it.length <= CatalogRemote.MAX_URL_LENGTH) {
                    address = it
                    error = null
                } else {
                    error = "地址过长，最多 ${CatalogRemote.MAX_URL_LENGTH} 个字符。"
                }
            },
            label = "https://example.org/index.json",
            useLabelAsPlaceholder = true,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            enabled = interactive,
            singleLine = true,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Uri, autoCorrectEnabled = false, imeAction = ImeAction.Go,
            ),
            keyboardActions = KeyboardActions(onGo = { submit() }),
        )
        val issue = error
        SettingsRow(
            issue ?: "仅访问你信任的站点",
            subtitle = "对方可见你的 IP 地址。请勿填写凭据或查询参数。确认导入后，地址将保存在本机当前账号下。",
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        Button(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
            enabled = interactive && address.isNotBlank() && issue == null,
            onClick = { submit() },
        ) { Text("获取并预览") }
    }
}

@Composable
private fun CheckingDocument() {
    LoadingHint(
        "正在读取并检查文件",
        Modifier.padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite },
    )
}

@Composable
internal fun CatalogBrowser(
    state: PluginState,
    fresh: Boolean,
    reading: Boolean,
    interactive: Boolean,
    pick: (PluginDocument) -> Unit,
    request: (PluginPrompt) -> Unit,
    kind: CatalogKind = CatalogKind.Community,
    onOnline: (PluginDocument, String) -> Unit,
) {
    val directory = state.directory(kind)
    val snapshot = directory.catalog
    if (snapshot == null || directory.catalogDamaged) {
        SettingsSection("目录不可用") {
            SettingsRow(if (directory.catalogDamaged) DAMAGED else "请返回并导入${kind.title}目录。")
        }
        return
    }
    var showIdentity by remember(snapshot) { mutableStateOf(false) }
    val indexUrl = if (kind == CatalogKind.Official) CatalogRemote.OFFICIAL_INDEX else directory.indexUrl
    val trust = kind.verificationLabel(snapshot.signed)
    SettingsSection("${kind.title} · ${snapshot.source}") {
        val host = indexUrl?.substringAfter("://")?.substringBefore('/') ?: "本地文件"
        val expiry = if (fresh) "有效至 ${catalogTime(snapshot.expiresAtMillis)}" else "索引已失效。$STALE"
        SettingNavRow("来源与审核信息", "$trust\n$host\n$expiry", if (showIdentity) "收起" else "查看") {
            showIdentity = !showIdentity
        }
        SettingsReveal(showIdentity) {
            CatalogIdentity(snapshot, kind)
            directory.catalogImportedAtMillis?.let {
                SettingsRowDivider()
                SettingsRow("上次导入", subtitle = catalogTime(it))
            }
            if (indexUrl != null) {
                SettingsRowDivider()
                SelectionContainer { SettingsRow("在线索引地址", subtitle = indexUrl) }
            }
        }
        SettingsRowDivider()
        if (reading) CheckingDocument() else {
            val document = PluginDocument.Index(kind)
            if (indexUrl != null) {
                val hint = when {
                    kind == CatalogKind.Official -> "检查 GitHub Releases，确认后更新目录。组件需单独安装。"
                    snapshot.signed -> "仅获取目录，确认后才会更新本机索引。"
                    else -> "未签名的在线目录只能从原地址更新。请先核对来源，再确认更新。"
                }
                SettingNavRow("检查更新", hint) {
                    if (interactive) onOnline(document, indexUrl)
                }
            }
            if (indexUrl == null || snapshot.signed) {
                if (indexUrl != null) SettingsRowDivider()
                val hint = if (indexUrl == null) "当前为离线目录。如需改用在线地址，请返回社区插件页并解除目录绑定。"
                    else "保留在线地址，不会自动安装或升级${kind.itemName}。"
                SettingNavRow("从文件更新索引", hint) {
                    if (interactive) pick(document)
                }
            }
        }
    }
    // Keep an expanded update in place when the user skips or restores its reminder.
    val listings = remember(state, kind) { state.listings(kind).sortedByDescending { it.upgrade } }
    val categories = remember(listings) { listings.map { it.entry.category }.distinct().sorted() }
    var query by remember(kind) { mutableStateOf(TextFieldValue()) }
    var category by remember(snapshot, directory.channel) { mutableStateOf<String?>(null) }
    var showCategories by remember(snapshot, directory.channel) { mutableStateOf(false) }
    var compatible by remember(kind) { mutableStateOf(false) }
    var updatesOnly by remember(snapshot, directory.channel) { mutableStateOf(false) }
    var expanded by remember(snapshot, directory.channel) { mutableStateOf<String?>(null) }
    SettingsSection("更新渠道与筛选") {
        SegmentedTextSwitch(
            options = listOf("稳定版", "预览版"),
            selectedIndex = if (directory.channel == "stable") 0 else 1,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            equalWidth = true,
            enabled = interactive,
            onSelect = { index ->
                val channel = if (index == 0) "stable" else "preview"
                if (channel != directory.channel) {
                    val notice = if (index == 1) "预览版可能不稳定。" else ""
                    request(PluginPrompt(
                        "切换到${channelName(channel)}？",
                        "${notice}仅切换当前账号的${kind.title}目录和更新提醒。已安装版本不会自动升级或降级。",
                        "切换", PluginChange.SelectChannel(channel, kind),
                    ))
                }
            },
        )
        TextField(
            value = query, onValueChange = { if (it.text.length <= 128) query = it },
            label = "搜索${kind.itemName}名、标识或作者", useLabelAsPlaceholder = true,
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
        if (listings.any { it.upgrade } || updatesOnly) {
            SettingsRowDivider()
            SettingSwitchRow(
                "只看更新", subtitle = "包括已跳过的版本", checked = updatesOnly,
                onCheckedChange = { updatesOnly = it },
            )
        }
    }
    val search = query.text.trim()
    val results = listings.filter { item ->
        val entry = item.entry
        (!updatesOnly || item.upgrade) && (!compatible || entry.compatible) && (category == null || category == entry.category) &&
            (search.isEmpty() || listOf(entry.name, entry.id, entry.author).any { it.contains(search, ignoreCase = true) })
    }
    SettingsSection("${channelName(directory.channel)} · ${results.size} 个${kind.itemName}") {
        if (results.isEmpty()) {
            SettingsRow(if (listings.isEmpty()) "当前渠道暂无${kind.itemName}" else "没有匹配的${kind.itemName}，请调整搜索或筛选条件。")
        }
        results.forEachIndexed { index, item ->
            if (index > 0) SettingsRowDivider()
            val entry = item.entry
            key(kind, entry.id, entry.channel) {
                val open = expanded == entry.id
                SettingNavRow(
                    entry.name, "${entry.category} · ${entry.author} · ${entry.version}\n${entry.id}",
                    if (!fresh && item.restriction == null) "仅供查看" else item.label,
                ) { expanded = if (open) null else entry.id }
                SettingsReveal(open) {
                    CatalogRelease(item, fresh, interactive && open, pick, request, indexUrl, onOnline, reading)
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
    indexUrl: String?,
    onOnline: (PluginDocument, String) -> Unit,
    reading: Boolean,
) {
    val entry = item.entry
    val old = item.installed?.pkg
    val status = item.restriction
    if (status != null) SettingsRow(status.first, subtitle = status.second)
    if (item.upgrade && old != null) {
        val added = entry.permissions - old.permissions
        val access = if (added.isEmpty()) "没有新增权限。"
        else "新增权限：${added.joinToString("、", transform = ::permissionName)}。"
        SettingsRow("${old.version} → ${entry.version}", subtitle = "${access}升级会停用此${item.kind.itemName}并清除授权。")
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
    if (item.upgrade && fresh) {
        UpdateReminder(item, interactive, request)
    }
    if (status != null) return
    if (!fresh) {
        SettingsRow("索引已失效", subtitle = STALE)
    } else if (reading) {
        CheckingDocument()
    } else {
        val document = PluginDocument.Archive(entry, item.kind)
        val selectFile = if (item.upgrade) "从文件选择升级包" else "从文件选择安装包"
        if (indexUrl != null) {
            Button(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                enabled = interactive,
                onClick = { onOnline(document, indexUrl) },
            ) { Text(if (item.upgrade) "下载并预览升级" else "下载并预览") }
            SettingNavRow(selectFile) { if (interactive) pick(document) }
        } else Button(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            enabled = interactive,
            onClick = { pick(document) },
        ) { Text(selectFile) }
    }
}

@Composable
private fun UpdateReminder(item: Listing, interactive: Boolean, request: (PluginPrompt) -> Unit) {
    val entry = item.entry
    val action = if (item.skipped) "恢复提醒" else "跳过此版"
    SettingsRow("更新提醒", subtitle = "仅影响当前渠道的此版本，仍可手动升级。", trailing = {
        TopBarAction(action, enabled = interactive) {
            request(PluginPrompt(
                "$action？", "${item.kind.title} · ${channelName(entry.channel)} · ${entry.version}\n${entry.id}\n已安装的版本保持不变。",
                action, PluginChange.SkipVersion(entry, !item.skipped, item.kind),
            ))
        }
    })
}
