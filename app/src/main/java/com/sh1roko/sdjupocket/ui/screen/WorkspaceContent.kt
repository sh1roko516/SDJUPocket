package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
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
internal fun WorkspaceLinks(
    workspace: Workspace, modules: ModuleSnapshot, tabs: Boolean, scroll: ScrollState,
    padding: PaddingValues, change: (Workspace) -> Unit,
) {
    val plugins = LocalPlugins.current
    val ids = if (tabs) workspace.tabs else workspace.actions
    val pluginOptions = if (tabs) emptyList() else plugins.pages.values.filterNot { it.spec.id in ids }
    fun title(id: String) = if (tabs) workspaceLabel(id) else plugins.actionLabel(id)
    val choices = (if (tabs) modules.tabs else modules.actions).filterNot { it.id in ids }
    val limit = if (tabs) Workspace.MAX_TABS else Workspace.MAX_ACTIONS
    val start = workspace.savedStart(modules)
    val deferred = tabs && start != workspace.safeStart(modules)
    fun update(next: List<String>) = change(
        if (tabs) workspace.copy(tabs = next, start = start.takeIf { it in next } ?: Workspace.HOME)
        else workspace.copy(actions = next),
    )
    WorkspaceHint(
        if (tabs) "建议保留 3 至 5 项。点名称设为起始页，拖动或点按手柄排序。概览和更多始终保留。"
        else "快捷动作会在概览打开对应页面。拖动或点按手柄排序。",
    )
    if (deferred) WorkspaceHint("本校暂未提供起始页“${workspaceLabel(start)}”，将从概览进入。切回支持的学校后自动恢复。")
    WorkspaceOrder(ids, scroll, padding, { it }, ::title, ::update) { id ->
        val enabled = if (tabs) modules.allowsTab(id) else modules.resolveAction(id) != null || id in plugins.pages
        val label = title(id) + when {
            deferred && id == start -> " · 保留起始页"
            !enabled -> " · 暂不可用"
            tabs && id == start -> " · 起始页"
            else -> ""
        }
        val select = if (tabs) Modifier.selectable(id == start, enabled, Role.RadioButton) {
            change(workspace.copy(start = id))
        } else Modifier
        Text(
            label, Modifier.weight(1f).then(select).heightIn(min = 48.dp).padding(vertical = 14.dp),
            color = when {
                !enabled -> MiuixTheme.colorScheme.onSurfaceVariantSummary
                tabs && id == start -> MiuixTheme.colorScheme.primary
                else -> MiuixTheme.colorScheme.onSurface
            },
        )
        if (id != Workspace.HOME && id != Workspace.MORE) TopBarAction("移除") { update(ids - id) }
    }
    if (tabs) WeekViewChoice(workspace, modules, change)
    if (ids.size == limit) WorkspaceHint("已达 $limit 项上限，移除后可以继续添加。")
    else if (choices.isNotEmpty()) SettingsSection(if (tabs) "添加页面" else "添加快捷动作") {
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
    modules: ModuleSnapshot, scroll: ScrollState, padding: PaddingValues,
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
            OverviewOptionsDialog(kind, current.options, tomorrow = current.offset == 1, dismiss = { selected = null }) {
                update(current.copy(options = it))
                selected = null
            }
        } else WorkspaceDialog(label(current), { selected = null }) {
            if (extension != null) {
                SettingsRow(extension.install.pkg.name, subtitle = "${extension.install.originLabel} · 效果预览")
                if (configurable) SettingNavRow("显示设置", "仅修改这张卡片") { editing = target }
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
                label(card) + if (!available) " · 暂不可用" else "", Modifier.weight(1f),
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
                tint = if (card.preferences != null || (kind != null && card.options.customized(kind))) {
                    colors.primary
                } else colors.onSurfaceVariantSummary,
            )
        }
    }
    if (canAdd && external.isNotEmpty()) SettingsSection("扩展卡片") {
        external.forEach { (type, binding) ->
            SettingActionRow(binding.title + " · " + binding.install.pkg.name, {
                if (plugins.current()) {
                    val card = WorkspaceCard(java.util.UUID.randomUUID().toString(), type)
                    change(workspace.copy(cards = cards + card))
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
