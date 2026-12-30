package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.sh1roko.sdjupocket.extensions.CatalogKind
import com.sh1roko.sdjupocket.extensions.PluginCodec
import com.sh1roko.sdjupocket.extensions.PluginState
import com.sh1roko.sdjupocket.extensions.catalog.CatalogRemote
import com.sh1roko.sdjupocket.extensions.catalog.CatalogSnapshot
import com.sh1roko.sdjupocket.ui.component.SettingNavRow
import com.sh1roko.sdjupocket.ui.component.SettingsReveal
import com.sh1roko.sdjupocket.ui.component.SettingsRow
import com.sh1roko.sdjupocket.ui.component.SettingsRowDivider
import com.sh1roko.sdjupocket.ui.component.SettingsSection

/** Only the selected source is contacted, and only on an explicit tap. */
@Composable
internal fun PluginVersions(
    state: PluginState,
    freshSources: Set<CatalogKind>,
    reading: PluginRead?,
    interactive: Boolean,
    pick: (PluginDocument) -> Unit,
    online: (PluginDocument, String) -> Unit,
    request: (PluginPrompt) -> Unit,
    onSelect: (String) -> Unit,
) {
    val groups = remember(state, freshSources) {
        buildList<CatalogKind?> { addAll(CatalogKind.entries); add(null) }
            .associateWith { state.versions(it, it in freshSources) }
            .filter { (kind, versions) ->
                versions.isNotEmpty() || kind?.let { state.directory(it).run { catalogDamaged || catalog != null } } == true
            }
    }
    val items = groups.values.flatten()
    val needsAttention = items.count { it.attention } + state.quarantined.size
    val hasSources = groups.keys.any { it != null }
    val document = (reading as? PluginRead.Picked)?.document
    var expanded by rememberSaveable { mutableStateOf<String?>(null) }
    SettingsSection("当前账号 · 支持 API 1 至 ${PluginCodec.API}") {
        val summary = when {
            items.isEmpty() && !hasSources && state.quarantined.isEmpty() -> "尚未安装扩展或绑定目录"
            needsAttention > 0 -> "$needsAttention 项待处理"
            else -> "已安装 ${items.size} 项"
        }
        val hint = if (items.isEmpty() && !hasSources) "返回扩展管理，选择来源后开始安装。"
            else "按本机索引显示。检查更新只读取对应来源，升级和回滚均需确认。"
        SettingsRow(summary, subtitle = hint)
        if (state.quarantined.isNotEmpty()) {
            SettingsRowDivider()
            SettingsRow("无法验证 ${state.quarantined.size} 个扩展", subtitle = "请返回扩展管理查看隔离项。")
        }
    }
    for ((kind, versions) in groups) key(kind) {
        val directory = kind?.let(state::directory)
        val catalog = directory?.catalog
        val damaged = directory?.catalogDamaged == true
        val fresh = kind in freshSources
        val url = if (kind == CatalogKind.Official) CatalogRemote.OFFICIAL_INDEX else directory?.indexUrl
        val label = kind?.sourceTitle ?: ExtensionSection.Local.label
        val title = if (catalog == null) label else "$label · ${channelName(directory.channel)}"
        SettingsSection(title) {
            when {
                damaged -> SettingsRow("来源记录损坏", subtitle = "此目录下的扩展已隔离，无法升级或回滚。")
                kind != null && catalog != null -> {
                    val expiry = if (fresh) "有效至 ${catalogTime(catalog.expiresAtMillis)}" else "索引已失效，请更新索引。撤回仍然生效。"
                    SettingsRow("${catalog.source} · #${catalog.sequence}", subtitle = "${kind.verificationLabel(catalog.signed)}\n$expiry")
                    SettingsRowDivider()
                    CatalogChecks(kind, catalog, url, (document as? PluginDocument.Index)?.kind == kind, interactive, pick, online)
                }
                kind == null -> SettingNavRow("从文件选择新版", "选择同一标识和来源的较高版本，预览后确认。") {
                    if (interactive) pick(PluginDocument.Local)
                }
            }
            for (item in versions) key(item.plugin.pkg.id) {
                val plugin = item.plugin
                val id = plugin.pkg.id
                val open = expanded == id
                val status = when {
                    plugin.blocked -> "已隔离"
                    item.update != null -> item.update.label
                    plugin.canRollback -> "可回滚"
                    else -> "详情"
                }
                val info = buildString {
                    append("本机 ${plugin.pkg.version}")
                    plugin.channel?.let { append(" · ${channelName(it)}") }
                    item.update?.let { append(" → ${it.entry.version}") }
                    item.directoryStatus?.let { append("\n$it") }
                    if (plugin.blocked) append("\n" + (catalog?.withdrawalNotice(id, plugin.pkg.version) ?: "无法确认版本来源。"))
                    else if (plugin.canRollback) append("\n可回滚至 ${plugin.rollbackVersion}")
                }
                SettingsRowDivider()
                SettingNavRow(plugin.pkg.name, info, if (open) "收起" else status) {
                    if (interactive) expanded = if (open) null else id
                }
                SettingsReveal(open) {
                    val enabled = interactive && open
                    if (item.update != null) {
                        CatalogRelease(item.update, fresh, enabled, pick, request, url, online,
                            (document as? PluginDocument.Archive)?.entry == item.update.entry)
                        SettingsRowDivider()
                    } else if (fresh) {
                        val reason = item.listing?.restriction
                        if (reason != null) SettingsRow("目录 ${item.listing.entry.version} · ${reason.first}", subtitle = reason.second)
                        else SettingsRow("当前渠道无发布记录")
                    }
                    PluginRollback(plugin, enabled, request)
                    SettingNavRow("管理安装与授权", id) { if (enabled) onSelect(id) }
                }
            }
        }
    }
}

@Composable
internal fun CatalogDiff(snapshot: CatalogSnapshot, previous: CatalogSnapshot?, kind: CatalogKind, state: PluginState) {
    val changes = remember(snapshot, previous) { snapshot.changesSince(previous) }
    var expanded by remember(snapshot) { mutableStateOf(false) }
    val title = if (previous == null) "首次导入" else "目录变更 · #${previous.sequence} → #${snapshot.sequence}"
    SettingsSection(title) {
        if (changes.isEmpty()) {
            SettingsRow("发布条目无变化", subtitle = "请核对上方的来源信息和有效期。")
        } else {
            val active = changes.count { it.after.installable }
            val unavailable = changes.size - active
            SettingNavRow("${changes.size} 条发布记录有变化", "在变动的条目中，$active 条兼容且在架，$unavailable 条不兼容或停止分发。",
                if (expanded) "收起" else "查看") { expanded = !expanded }
            SettingsReveal(expanded) {
                for (delta in changes) {
                    val entry = delta.after
                    val installed = state.plugins.find { it.pkg.id == entry.id }
                    val message = buildString {
                        append("${channelName(entry.channel)} · ${delta.changes.joinToString(" · ")}")
                        if (entry.status != "active") append("\n${entry.reason}")
                        else if (!entry.compatible) append("\n${entry.incompatibility()}")
                        if (installed != null && installed.installKind != kind) {
                            val canSwitch = entry.installable && kind.canSwitchFrom(installed.installKind)
                            append("\n已从${installed.originLabel}安装，")
                            append(if (canSwitch) "可在目录中单独确认换源。" else "无法覆盖。")
                        } else if (installed != null && entry.installable) {
                            val added = entry.permissions - installed.pkg.permissions
                            if (added.isNotEmpty()) append("\n新增权限 · ${added.joinToString("、", transform = ::permissionName)}")
                        }
                    }
                    SettingsRowDivider()
                    SettingsRow("${entry.name} ${entry.version}", subtitle = "$message\n${entry.id}")
                }
            }
        }
    }
}
