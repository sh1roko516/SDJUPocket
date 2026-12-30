package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.sh1roko.sdjupocket.modules.ModuleSnapshot
import com.sh1roko.sdjupocket.ui.component.*
import com.sh1roko.sdjupocket.workspace.Workspace
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun WorkspaceDialog(
    title: String,
    dismiss: () -> Unit,
    scroll: ScrollState = rememberScrollState(),
    footer: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(onDismissRequest = dismiss) {
        Card(Modifier.fillMaxWidth().imePadding().resultEntrance(), insideMargin = PaddingValues(8.dp)) {
            Row(Modifier.fillMaxWidth().padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), style = MiuixTheme.textStyles.title3, maxLines = 2, overflow = TextOverflow.Ellipsis)
                TopBarAction("关闭", onClick = dismiss)
            }
            Column(Modifier.weight(1f, fill = false).verticalScroll(scroll), content = content)
            footer?.invoke()
        }
    }
}

@Composable
internal fun WorkspaceHint(text: String) {
    Text(
        text, Modifier.padding(horizontal = 24.dp, vertical = 10.dp),
        style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
    )
}

@Composable
internal fun WorkspacePreview(
    workspace: Workspace, modules: ModuleSnapshot, section: Int, dirty: Boolean, rows: List<OverviewGridRow>,
) {
    val colors = MiuixTheme.colorScheme
    val start = workspace.safeStart(modules)
    val plugins = LocalPlugins.current
    val tabs = rememberDraftEntries(workspace, modules)
    fun tabLabel(entry: BarEntry): String = when (entry) {
        is BarEntry.Page -> workspaceLabel(entry.id)
        is BarEntry.Folder -> "文件夹 · ${entry.name}"
        is BarEntry.Action -> "动作 · ${plugins.actionLabel(entry.target.id)}"
    }
    val external = plugins.cards
    val cards = rows.flatMap { it.cards }
    fun title(card: com.sh1roko.sdjupocket.workspace.WorkspaceCard) = external[card.type]?.takeIf { card.supported }?.title ?: card.label
    val actions = workspace.actions.filter { modules.resolveAction(it) != null || it in plugins.pages }
    var expanded by rememberSaveable { mutableStateOf(false) }
    val labels = when (section) {
        2 -> cards.map { title(it) + it.width.suffix }
        3 -> actions.map(plugins::actionLabel)
        else -> tabs.map { tabLabel(it) + if (it.id == start) " · 起始页" else "" }
    }
    AppCard(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        insideMargin = PaddingValues(start = 14.dp, end = 6.dp, bottom = 12.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(workspace.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MiuixTheme.textStyles.title3)
            if (dirty) Text("未保存", color = colors.primary, style = MiuixTheme.textStyles.footnote2)
            TopBarAction("预览") { expanded = true }
        }
        key(section) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                labels.ifEmpty { listOf(if (section == 2) "未显示卡片" else "暂无快捷动作") }.forEach { title ->
                    Text(
                        title, Modifier.background(colors.primary.copy(alpha = 0.09f), RoundedCornerShape(9.dp))
                            .padding(horizontal = 9.dp, vertical = 6.dp),
                        color = colors.primary, style = MiuixTheme.textStyles.footnote1, maxLines = 1,
                    )
                }
            }
        }
    }
    if (expanded) WorkspaceDialog("工作区预览 · 示例数据", { expanded = false }) {
        SettingsRow("概览动作", subtitle = actions.joinToString(" · ", transform = plugins::actionLabel).ifEmpty { "无" })
        if (cards.isEmpty()) SettingsRow("未显示卡片")
        else {
            // Only compose one sample at a time, even if a template contains many clocks.
            var page by rememberSaveable { mutableIntStateOf(0) }
            val index = page.coerceIn(cards.indices)
            val card = cards[index]
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TopBarAction("上一张", enabled = index > 0) { page = index - 1 }
                Text("${index + 1}/${cards.size} · ${title(card)}${card.width.suffix}", Modifier.weight(1f),
                    style = MiuixTheme.textStyles.footnote1)
                TopBarAction("下一张", enabled = index < cards.lastIndex) { page = index + 1 }
            }
            Box(Modifier.fillMaxWidth().background(colors.primary.copy(alpha = 0.07f), RoundedCornerShape(16.dp)).padding(14.dp)) {
                key(card.instance) {
                    val ext = external[card.type]?.takeIf { card.supported }
                    if (ext != null) PluginCardPreview(ext.install.pkg, ext.configured(card.preferences).display)
                    else card.item?.let {
                        OverviewPreview(it, card.options, card.offset == 1, plugins.selectedPresentation(card, modules)?.display?.root)
                    }
                }
            }
        }
        SettingsRow("底栏 · 从${workspaceLabel(start)}进入", subtitle = tabs.joinToString("、", transform = ::tabLabel))
        for (folder in tabs.filterIsInstance<BarEntry.Folder>()) {
            SettingsRow(folder.name, subtitle = folder.targets.joinToString("、") { plugins.actionLabel(it.id) })
        }
        if (workspace.scheduleView != null) {
            val week = plugins.selectedWeek(workspace, modules)
            SettingsRow("课表默认视图", subtitle = week?.let { plugins.pageLabel(it.binding) } ?: "扩展暂不可用，使用内置周课表")
        }
        val missing = workspace.missing(modules, external.keys, plugins.pages.keys)
        if (missing.isNotEmpty()) SettingsRow("暂不可用", subtitle = missing.joinToString("、", transform = ::workspaceLabel))
    }
}
