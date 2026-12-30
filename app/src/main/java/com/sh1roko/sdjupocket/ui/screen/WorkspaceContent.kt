package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.sh1roko.sdjupocket.data.local.OverviewItem
import com.sh1roko.sdjupocket.modules.ModuleSnapshot
import com.sh1roko.sdjupocket.ui.component.*
import com.sh1roko.sdjupocket.workspace.CardWidth
import com.sh1roko.sdjupocket.workspace.Workspace
import com.sh1roko.sdjupocket.workspace.WorkspaceCard
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Settings
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val catalog = ModuleSnapshot()

internal fun workspaceLabel(id: String): String =
    catalog.tabs.find { it.id == id }?.title ?: catalog.actions.find { it.id == id }?.title
    ?: catalog.cards.find { it.id == id }?.title ?: id

internal fun PluginSurface.actionLabel(id: String): String =
    pages[id]?.let { "扩展 · ${pageLabel(it)}" } ?: workspaceLabel(id)

internal val WorkspaceCard.label: String
    get() = if (offset == 1) "明日课表" else item?.title ?: type

@Composable
internal fun WorkspaceActions(
    workspace: Workspace, modules: ModuleSnapshot, scroll: ScrollState,
    padding: PaddingValues, change: (Workspace) -> Unit,
) {
    val plugins = LocalPlugins.current
    val ids = workspace.actions
    val pluginOptions = plugins.pages.values.filterNot { it.spec.id in ids }
    val choices = modules.actions.filterNot { it.id in ids }
    val limit = Workspace.MAX_ACTIONS
    fun update(next: List<String>) = change(workspace.copy(actions = next))
    WorkspaceHint("这里的快捷动作显示在概览。拖动或点按手柄排序。")
    WorkspaceOrder(ids, scroll, padding, { it }, plugins::actionLabel, ::update) { id ->
        val enabled = modules.resolveAction(id) != null || id in plugins.pages
        Text(
            plugins.actionLabel(id) + if (enabled) "" else " · 暂不可用",
            Modifier.weight(1f).heightIn(min = 48.dp).padding(vertical = 14.dp),
            color = if (enabled) MiuixTheme.colorScheme.onSurface else MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        TopBarAction("移除") { update(ids - id) }
    }
    if (ids.size == limit) WorkspaceHint("已达 $limit 项上限，移除后可以继续添加。")
    else if (choices.isNotEmpty()) SettingsSection("添加快捷动作") {
        choices.forEach { option ->
            SettingActionRow(option.title, { update(ids + option.id) }, trailingText = "添加")
        }
    } else if (ids.isEmpty() && pluginOptions.isEmpty()) WorkspaceHint("暂无可用动作，可在内置组件中查看支持的功能。")
    if (ids.size < limit && pluginOptions.isNotEmpty()) SettingsSection("添加扩展页面") {
        pluginOptions.forEach { page ->
            SettingActionRow(plugins.pageLabel(page), {
                if (plugins.canOpen(page)) update(ids + page.spec.id)
            }, trailingText = "添加")
        }
    }
}

@Composable
internal fun WorkspaceCards(
    owner: String, workspace: Workspace, selection: MutableState<String?>,
    modules: ModuleSnapshot, rows: List<OverviewGridRow>, supportsGrid: Boolean,
    scroll: ScrollState, padding: PaddingValues,
    change: (Workspace) -> Unit, remove: (WorkspaceCard) -> Unit,
) {
    val cards = workspace.cards
    val plugins = LocalPlugins.current
    val external = plugins.cards
    var selected by selection
    var options by rememberSaveable { mutableStateOf(false) }
    fun update(new: WorkspaceCard) = change(workspace.copy(cards = cards.map {
        if (it.instance == new.instance) new else it
    }))
    fun label(card: WorkspaceCard): String {
        val group = cards.filter { it.label == card.label }
        val title = external[card.type]?.takeIf { card.supported }?.title ?: card.label
        return if (group.size > 1) "$title ${group.indexOf(card) + 1}" else title
    }
    val canAdd = cards.size < Workspace.MAX_CARDS
    if (selected == EDIT_GRID) WorkspaceGridDialog(
        workspace, rows, supportsGrid, ::label, dismiss = { selected = null }, change = change,
    )
    val current = cards.find { it.instance == selected }
    if (current != null) key(current.instance) {
        val kind = modules.resolveCard(current.type)
        val extension = external[current.type]?.takeIf { current.supported }
        val configurable = extension != null && (extension.card.settings != null || current.preferences != null)
        var editing by rememberSaveable(stateSaver = PluginEditorKey.saver) { mutableStateOf<PluginEditorKey?>(null) }
        val target = extension?.editorKey(owner, workspace, current.instance)
        LaunchedEffect(target, plugins.state, configurable) {
            if (plugins.state != null && (!configurable || target != editing)) editing = null
        }
        if (configurable && target != null && target == editing) {
            PluginSettingsDialog(
                extension, current.preferences, target, "应用到工作区草稿，保存方案后生效",
                draft = true, onDismiss = { editing = null },
            ) {
                if (plugins.current()) {
                    update(current.copy(preferences = it))
                    selected = null
                }
            }
        } else if (kind != null && options) {
            OverviewOptionsDialog(
                kind, current.options, tomorrow = current.offset == 1,
                presentation = plugins.selectedPresentation(current, modules)?.display?.root,
                dismiss = { selected = null },
            ) {
                update(current.copy(options = it))
                selected = null
            }
        } else WorkspaceDialog(label(current), { selected = null }) {
            var sizing by rememberSaveable { mutableStateOf(false) }
            SettingNavRow("卡片宽度", value = current.width.label) { sizing = true }
            if (sizing) CardWidthDialog(label(current), current.width, supportsGrid, dismiss = { sizing = false }) {
                update(current.copy(width = it))
                sizing = false
            }
            if (extension != null) {
                SettingsRow(extension.install.pkg.name, subtitle = "${extension.install.originLabel} · 效果预览")
                if (extension.presentedItem != null && !plugins.canPlace(extension)) {
                    SettingsRow("暂时无法转换", subtitle = "请检查对应内置模块和读取授权。")
                } else if (extension.presentedItem != null) {
                    SettingActionRow(
                        "转换为展示组件",
                        confirmAction("转换旧卡片？", "保留原位置、宽度和显隐状态。保存方案后原插件设置和备注将清除。", "转换") {
                            if (plugins.canPlace(extension)) {
                                update(extension.convertLegacy(current))
                                selected = null
                            }
                        },
                    )
                } else if (configurable) SettingNavRow("显示设置", "仅修改这张卡片") { editing = target }
                PluginCardPreview(extension.install.pkg, extension.configured(current.preferences).display)
            } else if (kind == null) {
                SettingsRow("组件暂不可用", subtitle = "已保留位置和配置，组件可用后自动恢复。")
                if (current.preferences != null) SettingActionRow(
                    "清除这张卡片的配置",
                    confirmAction("清除配置？", "将清除设置和备注，保留卡片位置。", "清除") {
                        update(current.copy(preferences = null))
                        selected = null
                    }, danger = true,
                )
            } else {
                CardPresentationChoice(current, modules, ::update)
                if (kind == OverviewItem.Schedule) {
                    SettingSwitchRow("显示明天的课程", current.offset == 1, {
                        update(current.copy(offset = if (it) 1 else 0))
                    })
                }
                SettingNavRow("显示设置", "仅修改这张卡片") { options = true }
            }
            if (canAdd && (kind != null || extension != null)) SettingActionRow("复制这张卡片", {
                val copy = current.copy(instance = java.util.UUID.randomUUID().toString())
                change(workspace.copy(cards = cards.toMutableList().apply { add(cards.indexOf(current) + 1, copy) }))
                selected = null
            })
            SettingActionRow("删除卡片", { remove(current); selected = null }, danger = true, trailingText = "删除")
        }
    }

    if (cards.isNotEmpty()) AppCard(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), insideMargin = PaddingValues(0.dp),
    ) {
        SettingNavRow("网格布局", "调整卡片宽度或交换位置", value = "${rows.size} 行") {
            selected = EDIT_GRID
        }
    }
    WorkspaceHint("开关控制显隐。点齿轮调整设置、复制或删除，拖动或点按手柄排序。")
    WorkspaceOrder(cards, scroll, padding, { it.instance }, ::label, { change(workspace.copy(cards = it)) }) { card ->
        val kind = modules.resolveCard(card.type)
        val available = card.available(modules, external.keys)
        val colors = MiuixTheme.colorScheme
        Row(
            Modifier.weight(1f).toggleable(card.visible, enabled = available, role = Role.Switch) {
                update(card.copy(visible = it))
            }.padding(vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (kind != null) FeatureIcon(kind.icon)
            Text(
                label(card) + card.width.suffix + if (!available) " · 暂不可用" else "", Modifier.weight(1f),
                color = if (card.visible && available) colors.onSurface else colors.onSurfaceVariantSummary,
            )
            Switch(checked = card.visible, enabled = available, onCheckedChange = null)
        }
        Box(
            Modifier.size(48.dp).clickable(role = Role.Button) { options = false; selected = card.instance },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                MiuixIcons.Settings, "管理${label(card)}卡片", Modifier.size(21.dp),
                tint = if (card.width != CardWidth.Auto || card.preferences != null || card.presentation != null || (kind != null && card.options.customized(kind))) {
                    colors.primary
                } else colors.onSurfaceVariantSummary,
            )
        }
    }
    if (canAdd && external.isNotEmpty()) SettingsSection("扩展卡片") {
        external.values.forEach { binding ->
            val title = binding.title + " · " + binding.install.pkg.name
            val item = binding.presentedItem
            if (item != null && !plugins.canPresent(binding, item, modules)) {
                SettingsRow(title, subtitle = "当前模块或授权不可用")
            } else SettingActionRow(title, {
                if (plugins.current() && (item == null || plugins.canPresent(binding, item, modules))) {
                    change(workspace.copy(cards = cards + binding.newOverviewCard()))
                }
            }, trailingText = "添加")
        }
    }
    if (!canAdd) WorkspaceHint("最多可以添加 ${Workspace.MAX_CARDS} 张卡片。")
    else if (modules.cards.isEmpty()) WorkspaceHint("暂无可用卡片，可在内置组件中查看支持的功能。")
    else SettingsSection("添加卡片 · 可以重复添加") {
        modules.cards.mapNotNull { modules.resolveCard(it.id) }.forEach { item ->
            SettingActionRow(item.title, {
                change(workspace.copy(cards = cards + WorkspaceCard.create(item)))
            }, trailingText = "添加")
        }
    }
}
