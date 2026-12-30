package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.sh1roko.sdjupocket.ui.component.*
import com.sh1roko.sdjupocket.workspace.Workspace
import com.sh1roko.sdjupocket.workspace.WorkspaceState
import top.yukonga.miuix.kmp.basic.TextField

internal fun WorkspaceState.updateCurrent(next: Workspace) =
    copy(workspaces = workspaces.map { if (it.id == activeId) next else it })

internal fun WorkspaceState.unusedName(name: String): String {
    val names = workspaces.map { it.name }.toSet()
    if (name !in names) return name
    return generateSequence(2) { it + 1 }.map { index ->
        val suffix = " ($index)"
        name.take(Workspace.MAX_NAME_LENGTH - suffix.length).dropLastWhile { it.isHighSurrogate() } + suffix
    }.first { it !in names }
}

@Composable
internal fun WorkspacePlans(state: WorkspaceState, change: (WorkspaceState) -> Unit) {
    val current = state.active
    val canAdd = state.workspaces.size < WorkspaceState.MAX_WORKSPACES
    var naming by rememberSaveable { mutableStateOf<Boolean?>(null) }
    naming?.let { duplicate ->
        val initial = if (duplicate) state.unusedName(current.name) else current.name
        var field by rememberSaveable(stateSaver = TextFieldValue.Saver) {
            mutableStateOf(TextFieldValue(initial, TextRange(0, initial.length)))
        }
        val name = field.text.trim()
        val valid = runCatching { current.copy(name = name).validate() }.isSuccess &&
            state.workspaces.none { it.name == name && (duplicate || it.id != current.id) }
        WorkspaceDialog(if (duplicate) "复制方案" else "重命名", { naming = null }) {
            TextField(
                value = field, label = "方案名称", singleLine = true,
                onValueChange = { if (it.text.length <= Workspace.MAX_NAME_LENGTH) field = it },
                modifier = Modifier.fillMaxWidth().padding(12.dp),
            )
            if (!valid) WorkspaceHint("请使用非空、未重复的名称，避免不可见字符。")
            TopBarAction("确定", enabled = valid) {
                if (duplicate) {
                    val copy = current.duplicate(name)
                    change(WorkspaceState(copy.id, state.workspaces + copy))
                } else change(state.updateCurrent(current.copy(name = name)))
                naming = null
            }
        }
    }
    SettingsSection("选择方案 · 保存后切换") {
        state.workspaces.forEachIndexed { index, item ->
            if (index > 0) SettingsRowDivider()
            SettingChoiceRow(item.name, item.id == current.id, { change(state.copy(activeId = item.id)) },
                subtitle = "${item.tabs.size} 个底栏入口 · ${item.cards.count { it.visible }} 张可见卡片 · ${item.actions.size} 个概览动作")
        }
    }
    val defaults = remember { WorkspaceState.migrate().active }
    val existing = state.workspaces.find { candidate ->
        candidate.tabs == defaults.tabs && candidate.navigation.isEmpty() && candidate.actions.isEmpty() &&
            candidate.start == defaults.start && candidate.scheduleView == null && candidate.pageSettings.isEmpty() &&
            candidate.cards.size == defaults.cards.size && candidate.cards.zip(defaults.cards).all { (card, expected) ->
                card == expected.copy(instance = card.instance)
            }
    }
    SettingsSection("管理“${current.name}”") {
        SettingNavRow("重命名") { naming = false }
        if (canAdd) SettingNavRow("复制为新方案", "可分别设置上课日、考试周等场景。") { naming = true }
        else SettingsRow("方案已满", subtitle = "删除其他方案后可以新建。也可长按应用图标，选择“安全启动”临时恢复默认布局。")
        if (canAdd || existing != null) SettingNavRow(
            "恢复默认工作区", existing?.let { "切换到使用默认布局的“${it.name}”。" } ?: "新建默认方案，保留已有方案。",
        ) {
            if (existing != null) change(state.copy(activeId = existing.id))
            else {
                val copy = defaults.duplicate(state.unusedName(defaults.name))
                change(WorkspaceState(copy.id, state.workspaces + copy))
            }
        }
        if (state.workspaces.size > 1) SettingActionRow(
            "删除当前方案", danger = true, trailingText = "删除",
            onClick = confirmAction("删除“${current.name}”？", "保存后此方案的布局和卡片设置将被删除。课程等业务数据不受影响。", "删除") {
                val others = state.workspaces.filterNot { it.id == current.id }
                change(WorkspaceState(others.first().id, others))
            },
        )
    }
}
