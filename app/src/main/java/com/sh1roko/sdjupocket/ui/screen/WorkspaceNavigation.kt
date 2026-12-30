package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.sh1roko.sdjupocket.modules.ModuleSnapshot
import com.sh1roko.sdjupocket.ui.component.*
import com.sh1roko.sdjupocket.workspace.NavShortcut
import com.sh1roko.sdjupocket.workspace.Workspace
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.MiuixTheme

private const val ADD_ACTION = "add-action"
private const val ADD_FOLDER = "add-folder"

/** The draft and its preview resolve the same entries as the live bar, without transient pages. */
@Composable
internal fun rememberDraftEntries(workspace: Workspace, modules: ModuleSnapshot): List<BarEntry> {
    val plugins = LocalPlugins.current
    return remember(workspace.tabs, workspace.navigation, modules, plugins) {
        val pages = workspace.tabs.mapNotNull { modules.resolveTab(it)?.let(MainTab::valueOf) }
        plugins.barEntries(workspace, modules, pages)
    }
}

@Composable
internal fun WorkspaceTabs(
    workspace: Workspace, modules: ModuleSnapshot, scroll: ScrollState, padding: PaddingValues,
    editor: MutableState<String?>, change: (Workspace) -> Unit,
) {
    val plugins = LocalPlugins.current
    val tabs = workspace.tabs
    val entries = rememberDraftEntries(workspace, modules)
    val links = workspace.navigation
    val start = workspace.savedStart(modules)
    val deferred = start != workspace.safeStart(modules)
    var editing by editor
    val payment = NavShortcut.PAYMENT
    val direct = links.filterValues { it.folder == null }.mapValues { it.value.targets.single() }
    val temporary = direct.entries.firstOrNull { it.value == payment }?.key
    val available = remember(modules, plugins) {
        buildList {
            if (modules.allowsTab(payment)) add(payment)
            modules.actions.forEach { add(it.id) }
            addAll(plugins.pages.keys)
        }.filter { plugins.canLaunchShortcut(it, modules) }
    }
    fun singleChoices(except: String?) = available.filterNot { id ->
        id in tabs || direct.any { it.key != except && it.value == id }
    }
    fun title(id: String): String {
        val link = links[id] ?: return workspaceLabel(id)
        return link.folder ?: plugins.actionLabel(link.targets.single())
    }
    fun update(ids: List<String>, entries: Map<String, NavShortcut> = links) {
        change(workspace.copy(
            tabs = ids, navigation = entries.filterKeys { it in ids },
            start = start.takeIf { it in ids } ?: Workspace.HOME,
        ))
    }

    WorkspaceHint("点页面名称设为起始页，点动作或文件夹编辑。拖动或点按手柄排序。概览和更多始终保留。")
    if (deferred) WorkspaceHint("本校暂未提供起始页“${workspaceLabel(start)}”，将从概览进入。切回支持的学校后自动恢复。")
    WorkspaceOrder(tabs, scroll, padding, { it }, ::title, { update(it) }) { id ->
        val link = links[id]
        val colors = MiuixTheme.colorScheme
        val entry = entries.find { it.id == id }
        val enabled = entry != null
        if (entry != null) {
            FeatureIcon(entry.icon(modules))
            Spacer(Modifier.width(8.dp))
        }
        val select = if (link != null) Modifier.clickable(role = Role.Button) { editing = id }
            else Modifier.selectable(id == start, enabled, Role.RadioButton) { change(workspace.copy(start = id)) }
        Column(Modifier.weight(1f).then(select).heightIn(min = 48.dp).padding(vertical = 12.dp)) {
            val suffix = when {
                deferred && id == start -> " · 保留起始页"
                !enabled -> " · 暂不可用"
                id == start -> " · 起始页"
                else -> ""
            }
            Text(
                title(id) + suffix,
                color = when {
                    !enabled -> colors.onSurfaceVariantSummary
                    id == start -> colors.primary
                    else -> colors.onSurface
                },
            )
            if (link != null) {
                val remaining = (entry as? BarEntry.Folder)?.targets?.size ?: 0
                val detail = if (link.folder == null) "快捷动作 · 点按编辑"
                    else "文件夹 · $remaining/${link.targets.size} 可用"
                Text(detail, style = MiuixTheme.textStyles.footnote2, color = colors.onSurfaceVariantSummary)
            }
        }
        if (id != Workspace.HOME && id != Workspace.MORE) {
            val remove = { update(tabs - id) }
            TopBarAction("移除", onClick = if (link?.folder == null) remove else confirmAction(
                "移除“${link.folder}”？", "这个文件夹和其中的快捷入口将从底栏移除。", "移除", remove,
            ))
        }
    }
    if (temporary != null || payment in tabs) SettingsSection("达达码") {
        SettingSwitchRow(
            "临时打开达达码", temporary != null,
            onCheckedChange = { checked ->
                if (checked) {
                    val id = NavShortcut.newId()
                    val entry = NavShortcut(targets = listOf(payment))
                    update(tabs.map { if (it == payment) id else it }, links + (id to entry))
                } else update(tabs.map { if (it == temporary) payment else it })
            },
            subtitle = "打开后点返回即可继续之前的操作。关闭后达达码作为常驻页面。" +
                if (start == payment) "开启时起始页会改为概览。" else "",
            enabled = payment in available,
        )
    }
    WeekViewChoice(workspace, modules, change)
    if (tabs.size == Workspace.MAX_TABS) {
        WorkspaceHint("底栏已满，移除一项后可以添加页面、动作或文件夹。")
    } else {
        val pages = modules.tabs.filterNot { it.id in tabs || (it.id == payment && temporary != null) }
        if (pages.isNotEmpty()) SettingsSection("添加页面") {
            pages.forEach { page ->
                SettingActionRow(page.title, { update(tabs + page.id) }, trailingText = "添加")
            }
        }
        if (available.isNotEmpty()) SettingsSection("添加快捷入口") {
            if (singleChoices(null).isNotEmpty()) SettingNavRow("快捷动作", "打开一个功能，返回时留在原页面。") {
                editing = ADD_ACTION
            }
            SettingNavRow("文件夹", "把多个常用动作放到一起。") { editing = ADD_FOLDER }
        }
    }
    val entryId = editing ?: return
    val current = links[entryId]
    val create = entryId == ADD_ACTION || entryId == ADD_FOLDER
    if ((create && tabs.size == Workspace.MAX_TABS) || (!create && current == null)) {
        LaunchedEffect(entryId) { editing = null }
        return
    }
    fun apply(value: NavShortcut) {
        val id = if (create) NavShortcut.newId() else entryId
        update(if (create) tabs + id else tabs, links + (id to value))
        editing = null
    }
    if (entryId == ADD_FOLDER || current?.folder != null) {
        key(entryId) { FolderEditor(current, available, dismiss = { editing = null }, apply = ::apply) }
    } else WorkspaceDialog(if (create) "添加快捷动作" else "更换快捷动作", { editing = null }) {
        val choices = singleChoices(entryId)
        if (choices.isEmpty()) WorkspaceHint("暂无其他可用动作，启用对应组件后可重试。")
        for (target in choices) {
            SettingChoiceRow(
                plugins.actionLabel(target), target == direct[entryId], {
                    if (plugins.canLaunchShortcut(target, modules)) apply(NavShortcut(targets = listOf(target)))
                },
                subtitle = if (target == payment) "临时显示，返回后继续之前的操作" else null,
            )
        }
    }
}

@Composable
private fun FolderEditor(
    current: NavShortcut?, available: List<String>, dismiss: () -> Unit, apply: (NavShortcut) -> Unit,
) {
    val plugins = LocalPlugins.current
    val initial = current?.folder.orEmpty()
    var field by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(initial, TextRange(initial.length)))
    }
    var chosen by rememberSaveable { mutableStateOf(current?.targets.orEmpty()) }
    var sorting by rememberSaveable { mutableStateOf(false) }
    val scroll = key(sorting) { rememberScrollState() }
    val name = field.text.trim()
    val valid = NavShortcut.validName(name)
    val limit = NavShortcut.MAX_TARGETS
    val issue = when {
        !valid -> "请填写名称"
        chosen.isEmpty() -> "请选择动作"
        chosen.any { it !in available && it !in current?.targets.orEmpty() } -> "请移除失效项"
        else -> null
    }
    WorkspaceDialog(
        if (current == null) "添加文件夹" else "编辑文件夹", dismiss, scroll,
        footer = {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TopBarAction(if (sorting) "选择" else "排序", enabled = sorting || chosen.size > 1) { sorting = !sorting }
                Text(issue ?: "已选 ${chosen.size}/$limit", Modifier.weight(1f), style = MiuixTheme.textStyles.footnote1)
                TopBarAction("应用", enabled = issue == null) { apply(NavShortcut(name, chosen)) }
            }
        },
    ) {
        if (sorting) {
            WorkspaceHint("拖动或点按手柄调整顺序。点「选择」可修改名称和动作。")
            WorkspaceOrder(chosen, scroll, PaddingValues(), { it }, plugins::actionLabel, { chosen = it.toList() }) {
                Text(plugins.actionLabel(it), Modifier.weight(1f).padding(vertical = 14.dp))
            }
        } else {
            TextField(
                value = field, label = "文件夹名称（最多 ${NavShortcut.MAX_NAME} 字）", singleLine = true,
                onValueChange = { if (it.text.length <= NavShortcut.MAX_NAME) field = it },
                modifier = Modifier.fillMaxWidth().padding(12.dp),
            )
            if (!valid && field.text.isNotEmpty()) WorkspaceHint("请输入有效名称，避免空白或不可见字符。")
            WorkspaceHint("选择 1 至 $limit 个动作。应用后请保存工作区。")
            for (id in chosen.filterNot { it in available }) {
                SettingActionRow("${plugins.actionLabel(id)} · 暂不可用", {
                    chosen = chosen - id
                }, trailingText = "移除")
            }
            for (id in available) {
                val selected = id in chosen
                SettingSwitchRow(
                    plugins.actionLabel(id), selected,
                    { checked ->
                        if (!checked) chosen = chosen - id
                        else if (id !in chosen && chosen.size < limit) chosen = chosen + id
                    },
                    subtitle = if (id == NavShortcut.PAYMENT) "临时打开达达码" else null,
                    enabled = selected || chosen.size < limit,
                )
            }
        }
    }
}
