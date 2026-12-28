package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.sh1roko.sdjupocket.extensions.PluginChange
import com.sh1roko.sdjupocket.extensions.PluginExample
import com.sh1roko.sdjupocket.extensions.PluginState
import com.sh1roko.sdjupocket.ui.component.SettingNavRow
import com.sh1roko.sdjupocket.ui.component.SettingSwitchRow
import com.sh1roko.sdjupocket.ui.component.SettingsReveal
import com.sh1roko.sdjupocket.ui.component.SettingsRow
import com.sh1roko.sdjupocket.ui.component.SettingsRowDivider
import com.sh1roko.sdjupocket.ui.component.SettingsSection
import com.sh1roko.sdjupocket.ui.component.TopBarAction

@Composable
internal fun PluginList(
    state: PluginState,
    reading: PluginRead?,
    interactive: Boolean,
    fresh: Boolean,
    pick: (PluginDocument) -> Unit,
    onExample: (PluginExample) -> Unit,
    onBrowse: () -> Unit,
    onSelect: (String) -> Unit,
    request: (PluginPrompt) -> Unit,
) {
    val document = (reading as? PluginRead.Picked)?.document
    PluginExamples(state.plugins.isEmpty(), (reading as? PluginRead.Bundled)?.example, interactive, onExample)
    SettingsSection("本地安装 · 仅当前账号") {
        if (document == PluginDocument.Local) {
            SettingsRow("正在检查插件包…", modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        } else {
            SettingNavRow("从文件安装", subtitle = "手动导入 .sdplugin，发布者身份未经验证。支持离线卡片和页面。") {
                if (interactive) pick(PluginDocument.Local)
            }
        }
        if (state.plugins.isNotEmpty() || state.paused) {
            SettingsRowDivider()
            PausePlugins(state.paused, interactive, request)
        }
    }
    if (state.plugins.isNotEmpty()) SettingsSection("已安装 · ${state.plugins.size}") {
        state.plugins.forEachIndexed { index, plugin ->
            if (index > 0) SettingsRowDivider()
            val status = when {
                plugin.blocked && state.catalogDamaged -> "目录损坏"
                plugin.blocked && state.catalog?.blocks(plugin.pkg.id, plugin.pkg.version) == true -> "安全撤回"
                plugin.blocked -> "已隔离"
                !plugin.ready -> "待授权"
                !plugin.enabled -> "未启用"
                state.paused -> "已暂停"
                else -> "已启用"
            }
            val origin = if (plugin.channel == null) "本地安装" else "第三方目录 · ${channelName(plugin.channel)}"
            SettingNavRow(plugin.pkg.name, "$origin\n${plugin.pkg.id} · ${plugin.pkg.version}", status) { onSelect(plugin.pkg.id) }
        }
    }
    CatalogSummary(state, fresh, document == PluginDocument.Index, interactive, pick, onBrowse, request)
    if (state.quarantined.isNotEmpty()) {
        SettingsSection("已隔离 · 无法验证插件包") {
            state.quarantined.sorted().forEachIndexed { index, id ->
                if (index > 0) SettingsRowDivider()
                SettingsRow(id, subtitle = "插件不会运行。移除后可从可信来源重新安装。", trailing = {
                    TopBarAction("移除", enabled = interactive) { request(removePluginPrompt(id)) }
                })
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
            "从示例开始", subtitle = "先预览效果，再决定是否安装。示例不会自动启用或获得授权。",
            onClick = { if (interactive) expanded = !expanded },
            trailing = { ExpandLabel(expanded) },
        )
        SettingsReveal(expanded) {
            for (example in PluginExample.entries) {
                SettingsRowDivider()
                val description = when (example) {
                    PluginExample.Note -> "无需授权 · 在概览写一条提醒"
                    PluginExample.Course -> "读取课表 · 查看下一节课和开始时间"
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
        "暂停全部插件", checked = paused, enabled = interactive,
        subtitle = if (paused) "已暂停，可逐个检查或移除插件。内置模块仍可用。" else "保留启用状态和授权，暂时隐藏全部插件卡片、页面和快捷动作。",
        onCheckedChange = { pause ->
            val action = if (pause) "暂停" else "恢复"
            request(PluginPrompt(
                "${action}全部插件？",
                if (pause) "所有插件将停止显示数据。恢复时会沿用原有授权和启用状态。"
                else "已启用的插件将按原有授权恢复显示。未启用和已隔离的插件会继续停用。",
                action, PluginChange.Pause(pause),
            ))
        },
    )
}
