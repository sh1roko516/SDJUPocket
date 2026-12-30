package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.sh1roko.sdjupocket.extensions.BundledOfficial
import com.sh1roko.sdjupocket.extensions.CatalogKind
import com.sh1roko.sdjupocket.extensions.InstalledPlugin
import com.sh1roko.sdjupocket.extensions.PluginChange
import com.sh1roko.sdjupocket.extensions.PluginCodec
import com.sh1roko.sdjupocket.extensions.PluginExample
import com.sh1roko.sdjupocket.extensions.PluginState
import com.sh1roko.sdjupocket.ui.component.InkScaffold
import com.sh1roko.sdjupocket.ui.component.InkScrollPane
import com.sh1roko.sdjupocket.ui.component.PageContent
import com.sh1roko.sdjupocket.ui.component.SegmentedTextSwitch
import com.sh1roko.sdjupocket.ui.component.SettingNavRow
import com.sh1roko.sdjupocket.ui.component.SettingSwitchRow
import com.sh1roko.sdjupocket.ui.component.SettingsReveal
import com.sh1roko.sdjupocket.ui.component.SettingsRow
import com.sh1roko.sdjupocket.ui.component.SettingsRowDivider
import com.sh1roko.sdjupocket.ui.component.SettingsSection
import com.sh1roko.sdjupocket.ui.component.TopBarAction
import com.sh1roko.sdjupocket.ui.component.pageInteraction
import com.sh1roko.sdjupocket.ui.component.pageWidth
import com.sh1roko.sdjupocket.ui.component.slideBetweenTabs

internal enum class ExtensionSection(val kind: CatalogKind?) {
    Official(CatalogKind.Official), Community(CatalogKind.Community), Local(null);

    val label get() = kind?.title ?: "本地安装"

    fun source(community: CatalogKind) = if (this == Community) community else kind

    companion object {
        fun forKind(kind: CatalogKind?) = if (kind?.isCommunity == true) Community else entries.first { it.kind == kind }
    }
}

internal fun PluginState.initialSection(): ExtensionSection {
    // Take returning users directly to their existing installs, even after the single-directory upgrade.
    val installed = plugins.map { ExtensionSection.forKind(it.installKind) }.toSet()
    return ExtensionSection.entries.firstOrNull { it in installed }
        ?: ExtensionSection.entries.firstOrNull { tab ->
            if (tab == ExtensionSection.Community) communitySources.isNotEmpty()
            else tab.kind?.let { directory(it).run { catalog != null || catalogDamaged } } == true
        }
        ?: ExtensionSection.Official
}

@Composable
internal fun ExtensionScaffold(
    section: ExtensionSection,
    interactive: Boolean,
    onSection: (ExtensionSection) -> Unit,
    onVersions: () -> Unit,
    onBack: () -> Unit,
    content: @Composable (ExtensionSection, Boolean) -> Unit,
) {
    InkScaffold("扩展管理", onBack, Modifier.imePadding(), actions = {
        TopBarAction("版本管理", enabled = interactive, onClick = onVersions)
    }) { insets ->
        InkScrollPane(insets, Modifier.pageWidth(), header = {
            SegmentedTextSwitch(
                options = ExtensionSection.entries.map { it.label },
                selectedIndex = section.ordinal,
                onSelect = { if (interactive) onSection(ExtensionSection.entries[it]) },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                equalWidth = true,
                enabled = interactive,
            )
        }) { padding ->
            AnimatedContent(
                targetState = section,
                modifier = Modifier.fillMaxSize().clipToBounds(),
                transitionSpec = { slideBetweenTabs(targetState.ordinal > initialState.ordinal) },
                label = "extension source",
            ) { page ->
                val current = page == section && interactive
                Box(Modifier.fillMaxSize().pageInteraction(current)) {
                    PageContent(padding, contentPadding = PaddingValues(bottom = 24.dp)) {
                        content(page, current)
                    }
                }
            }
        }
    }
}

internal fun PluginState.selectedCommunity(slot: Int?): CatalogKind =
    communitySources.find { it.slot == slot }
        ?: communitySources.firstOrNull { kind -> plugins.any { it.installKind == kind } }
        ?: communitySources.firstOrNull() ?: CatalogKind.Community

internal val CatalogKind.sourceTitle get() = if (isCommunity) "社区来源 $slot" else title

internal fun PluginState.sourceLabel(kind: CatalogKind): String =
    "来源 ${kind.slot} · ${directory(kind).catalog?.source ?: "目录无法验证"}"

internal fun PluginState.sourceInfo(kind: CatalogKind): String {
    val directory = directory(kind)
    val catalog = directory.catalog ?: return "无法核实来源，请检查关联的插件"
    val location = directory.indexUrl ?: "本地文件"
    return if (catalog.signed) "$location\n已验签 · ${catalog.fingerprint}" else "$location · 未签名"
}

@Composable
private fun CommunityChooser(
    state: PluginState,
    selected: CatalogKind,
    interactive: Boolean,
    onCommunity: (CatalogKind) -> Unit,
    onAdd: () -> Unit,
) {
    var expanded by rememberSaveable(selected.slot) { mutableStateOf(false) }
    val sources = state.communitySources
    SettingsSection("当前账号 · ${sources.size} / ${CatalogKind.communities.size} 个社区来源") {
        if (sources.size > 1) {
            SettingNavRow("社区来源", state.sourceLabel(selected), if (expanded) "收起" else "切换") {
                if (interactive) expanded = !expanded
            }
            SettingsReveal(expanded) {
                for (kind in sources) {
                    SettingsRowDivider()
                    val count = state.plugins.count { it.installKind == kind }
                    val info = state.sourceInfo(kind)
                    SettingNavRow(
                        state.sourceLabel(kind), info, if (kind == selected) "已选" else "已装 $count",
                    ) {
                        if (interactive) {
                            expanded = false
                            onCommunity(kind)
                        }
                    }
                }
            }
        } else SettingsRow("社区来源", subtitle = state.sourceLabel(selected))
        SettingsRowDivider()
        if (state.availableSource != null) {
            SettingNavRow("添加来源", "并列管理多个目录，已有插件保持不变。") {
                if (interactive) onAdd()
            }
        } else SettingsRow("已达来源上限", subtitle = "请先解除不再使用的社区目录绑定。")
    }
}

@Composable
internal fun PluginList(
    state: PluginState,
    reading: PluginRead?,
    interactive: Boolean,
    fresh: Boolean,
    pick: (PluginDocument) -> Unit,
    section: ExtensionSection,
    community: CatalogKind,
    onCommunity: (CatalogKind) -> Unit,
    onAddSource: () -> Unit,
    onOnline: (PluginDocument, String) -> Unit,
    onExample: (PluginExample) -> Unit,
    onBundle: () -> Unit,
    onBrowse: () -> Unit,
    onSelect: (String) -> Unit,
    request: (PluginPrompt) -> Unit,
) {
    val document = (reading as? PluginRead.Picked)?.document
    val kind = section.source(community)
    val installed = state.plugins.filter { it.installKind == kind }
    if (state.paused || state.plugins.isNotEmpty()) {
        val running = if (state.paused) 0 else state.plugins.count { it.enabled && it.ready && !it.blocked }
        SettingsSection("当前账号 · 已启用 $running / ${state.plugins.size} 个扩展") {
            PausePlugins(state.paused, interactive, request)
        }
    }
    if (section == ExtensionSection.Community && state.communitySources.isNotEmpty()) {
        CommunityChooser(state, community, interactive, onCommunity, onAddSource)
    }
    if (installed.isNotEmpty()) SettingsSection("已安装的${kind?.title ?: "本地扩展"} · ${installed.size}") {
        val directory = kind?.let(state::directory)
        installed.forEachIndexed { index, plugin ->
            if (index > 0) SettingsRowDivider()
            val status = when {
                plugin.blocked && directory?.catalogDamaged == true -> "目录损坏"
                plugin.blocked && directory?.catalog?.blocks(plugin.pkg.id, plugin.pkg.version) == true -> "安全撤回"
                plugin.blocked -> "已隔离"
                !plugin.ready -> "待授权"
                !plugin.enabled -> "未启用"
                state.paused -> "已暂停"
                else -> "已启用"
            }
            val update = if (fresh) state.updateFor(plugin) else null
            val version = buildString {
                append(plugin.pkg.version)
                if (plugin.isBundledOfficial()) append(" · 随应用提供")
                plugin.channel?.let { append(" · ").append(channelName(it)) }
                if (update != null) append(" · 可更新至 ").append(update.version)
            }
            SettingNavRow(plugin.pkg.name, "$version\n${plugin.pkg.id}", status) {
                if (interactive) onSelect(plugin.pkg.id)
            }
        }
    }
    if (kind == null) {
        SettingsSection("安装到当前账号") {
            if (document == PluginDocument.Local) {
                SettingsRow("正在检查扩展包…", modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            } else {
                SettingNavRow("从文件安装", subtitle = "手动导入 .sdplugin，无法核实发布者身份。签名包请从对应目录安装。") {
                    if (interactive) pick(PluginDocument.Local)
                }
            }
        }
        PluginExamples(installed.isEmpty(), (reading as? PluginRead.Bundled)?.example, interactive, onExample)
    } else {
        if (kind == CatalogKind.Official) {
            BundledOffer(state, reading == PluginRead.OfficialBundle, interactive, onBundle)
        }
        key(kind) {
            CatalogSummary(state, fresh, document is PluginDocument.Index, interactive, pick, onBrowse, request, kind, onOnline)
        }
    }
    if (state.quarantined.isNotEmpty()) {
        SettingsSection("当前账号 · 无法验证的扩展") {
            state.quarantined.sorted().forEachIndexed { index, id ->
                if (index > 0) SettingsRowDivider()
                SettingsRow(id, subtitle = "扩展已隔离，不会运行。移除后可从可信来源重新安装。", trailing = {
                    TopBarAction("移除", enabled = interactive) { request(removePluginPrompt(id)) }
                })
            }
        }
    }
}

internal fun InstalledPlugin.isBundledOfficial() =
    installKind == CatalogKind.Official && pkg.id == BundledOfficial.ID && pkg.sha256 == BundledOfficial.SHA256

@Composable
private fun BundledOffer(state: PluginState, reading: Boolean, interactive: Boolean, open: () -> Unit) {
    val item = state.plugins.find { it.pkg.id == BundledOfficial.ID }
    // The matching row in the installed section already leads directly to management.
    if (item?.isBundledOfficial() == true) return
    val directory = state.directory(CatalogKind.Official)
    val unavailable = when {
        directory.catalogDamaged -> "目录损坏，暂时无法确认内置版的安全状态。"
        BundledOfficial.ID in state.quarantined -> "请先处理此组件的隔离记录。"
        item != null && item.installKind != CatalogKind.Official -> "已通过其他来源安装，不可直接覆盖。"
        directory.catalog?.blocks(BundledOfficial.ID, BundledOfficial.VERSION) == true -> "此版本已撤回，请检查更新。"
        else -> null
    }
    val version = BundledOfficial.VERSION
    SettingsSection("随应用提供") {
        if (unavailable != null) {
            SettingsRow(BundledOfficial.NAME, subtitle = unavailable)
        } else {
            val action = when {
                reading -> "检查中"
                item == null -> "预览"
                PluginCodec.version(item.pkg.version) > PluginCodec.version(version) -> "恢复内置版"
                else -> "预览"
            }
            SettingNavRow(BundledOfficial.NAME, "$version · 下一节课与待交作业", action) {
                if (interactive) open()
            }
        }
    }
}

@Composable
private fun PluginExamples(
    empty: Boolean,
    reading: PluginExample?,
    interactive: Boolean,
    open: (PluginExample) -> Unit,
) {
    var expanded by rememberSaveable(empty) { mutableStateOf(empty) }
    SettingsSection("内置示例") {
        SettingsRow(
            "从示例开始", subtitle = "先预览再安装，是否授权和启用由你决定。",
            onClick = { if (interactive) expanded = !expanded },
            trailing = { ExpandLabel(expanded) },
        )
        SettingsReveal(expanded) {
            for (example in PluginExample.entries) {
                SettingsRowDivider()
                val description = when (example) {
                    PluginExample.Note -> "无需授权 · 在概览写一条提醒"
                    PluginExample.Course -> "读取课表 · 查看下一节课和开始时间"
                    PluginExample.Week -> "读取本周离线课表 · 按天查看课程、时间和地点"
                    PluginExample.Homework -> "读取作业摘要 · 查看待交数量和最近截止时间"
                }
                SettingNavRow(example.title, description, value = if (reading == example) "检查中" else null) {
                    if (interactive && expanded) open(example)
                }
            }
        }
    }
}

@Composable
internal fun PausePlugins(paused: Boolean, interactive: Boolean, request: (PluginPrompt) -> Unit) {
    SettingSwitchRow(
        "暂停全部扩展", checked = paused, enabled = interactive,
        subtitle = if (paused) "已暂停，可逐个检查或移除扩展。应用原有功能仍可用。"
            else "包括随应用提供的官方扩展。保留授权和设置，不影响课表等原有功能。",
        onCheckedChange = { pause ->
            val action = if (pause) "暂停" else "恢复"
            request(PluginPrompt(
                "${action}全部扩展？",
                if (pause) "当前账号的三类扩展都将暂停，卡片、页面和快捷操作会隐藏。恢复时会沿用原有授权和启用状态。"
                else "已启用的扩展将按原有授权恢复显示。未启用和已隔离的扩展会继续停用。",
                action, PluginChange.Pause(pause),
            ))
        },
    )
}
