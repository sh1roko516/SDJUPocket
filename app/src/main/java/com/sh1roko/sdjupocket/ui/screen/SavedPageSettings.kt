package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.sh1roko.sdjupocket.ui.component.*
import com.sh1roko.sdjupocket.workspace.Workspace
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

private const val PER_PAGE = 8

/** Old page settings survive removal. Let the owner reclaim individual slots without a reinstall. */
@Composable
internal fun SavedPageSettings(workspace: Workspace, change: (Workspace) -> Unit) {
    val records = workspace.pageSettings
    if (records.isEmpty()) return
    val plugins = LocalPlugins.current
    var show by rememberSaveable { mutableStateOf(false) }
    SettingsSection("扩展页面") {
        SettingNavRow("管理页面设置", "本方案已保存 ${records.size} 份，移除扩展后仍会保留。") { show = true }
    }
    if (!show) return
    val list = remember(records) { records.keys.toList() }
    var offset by rememberSaveable { mutableIntStateOf(0) }
    val last = list.lastIndex / PER_PAGE
    val index = offset.coerceIn(0, last)
    WorkspaceDialog("扩展页面设置", { show = false }) {
        WorkspaceHint("清除后会恢复该页面卡片的默认值。保存工作区后生效，不影响概览或其他方案。")
        if (last > 0) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TopBarAction("上一页", index > 0) { offset = index - 1 }
            Text("${index + 1} / ${last + 1}", Modifier.weight(1f), textAlign = TextAlign.Center)
            TopBarAction("下一页", index < last) { offset = index + 1 }
        }
        list.drop(index * PER_PAGE).take(PER_PAGE).forEach { slot ->
            key(slot) {
                val page = plugins.pages[slot.page]
                val card = page?.cards?.find { it.card.id == slot.card }
                val label = if (page != null && card != null) "${page.title} · ${card.card.title}" else "暂不可用"
                SettingsRow(
                    label,
                    subtitle = "${slot.page} · ${slot.card.substringAfter('/')}",
                    onClick = confirmAction("清除此项设置？", "将删除“$label”的设置和备注。", "清除") {
                        change(workspace.copy(pageSettings = records - slot))
                    },
                    trailing = {
                        Text("清除", Modifier.padding(vertical = 4.dp),
                            style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.error)
                    },
                )
            }
        }
    }
}
