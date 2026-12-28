package com.sh1roko.sdjupocket.ui.screen

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.sh1roko.sdjupocket.modules.ModuleSnapshot
import com.sh1roko.sdjupocket.ui.component.*
import com.sh1roko.sdjupocket.workspace.*
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Keep the original alongside the draft so rotation cannot turn a stale edit into a fresh one. */
internal data class WorkspaceDraft(val source: WorkspaceState, val value: WorkspaceState = source) {
    val dirty get() = value != source

    fun commit(modules: ModuleSnapshot): WorkspaceState {
        val original = source.workspaces.associateBy { it.id }
        return value.copy(workspaces = value.workspaces.map { item ->
            val previous = original[item.id]
            val next = if (item.id == value.activeId || previous != item)
                item.copy(start = item.safeStart(modules)) else item
            if (previous == null || next == previous) next else next.copy(revision = previous.revision + 1)
        })
    }

    companion object {
        val saver = Saver<WorkspaceDraft, ByteArray>(
            save = { draft ->
                if (!draft.dirty) null else try {
                    val buffer = ByteArrayOutputStream()
                    GZIPOutputStream(buffer).bufferedWriter().use {
                        it.appendLine(WorkspaceCodec.encode(draft.source))
                        it.write(WorkspaceCodec.encode(draft.value))
                    }
                    buffer.toByteArray().takeIf { it.size <= 128 * 1024 }
                } catch (_: IllegalArgumentException) {
                    // A draft can temporarily exceed the disk limit. Never crash while saving instance state.
                    null
                }
            },
            restore = { bytes ->
                runCatching {
                    GZIPInputStream(bytes.inputStream()).bufferedReader().use {
                        WorkspaceDraft(
                            WorkspaceCodec.decodeBackup(requireNotNull(it.readLine())),
                            WorkspaceCodec.decodeBackup(requireNotNull(it.readLine())),
                        )
                    }
                }.getOrNull()
            },
        )
    }
}

internal data class RemovedWorkspaceCard(val card: WorkspaceCard, val position: Int) {
    fun restore(workspace: Workspace): Workspace {
        if (workspace.cards.size >= Workspace.MAX_CARDS || workspace.cards.any { it.instance == card.instance }) return workspace
        return workspace.copy(cards = workspace.cards.toMutableList().apply { add(position.coerceIn(0, size), card) })
    }
}

@Composable
internal fun WorkspaceScreen(
    state: WorkspaceState,
    modules: ModuleSnapshot,
    onSave: suspend (WorkspaceState) -> Boolean,
    recovery: Boolean,
    guardExit: (Boolean) -> Unit,
    requestedExit: Boolean,
    cancelExit: () -> Unit,
    onBack: () -> Unit,
    active: Boolean,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val stillActive by rememberUpdatedState(active)
    var draft by rememberSaveable(stateSaver = WorkspaceDraft.saver) { mutableStateOf(WorkspaceDraft(state)) }
    // A write may have finished while Android was recreating the activity.
    val dirty = draft.dirty && (draft.source == state || draft.commit(modules) != state)
    val baseline = if (dirty) draft.source else state
    val current = if (dirty) draft.value else state
    val workspace = current.active
    val conflict = dirty && draft.source != state
    var resolving by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    var operation by remember { mutableStateOf<String?>(null) }
    var section by rememberSaveable { mutableIntStateOf(0) }
    var removed by remember(workspace.id) { mutableStateOf<RemovedWorkspaceCard?>(null) }
    val accessibility = LocalAccessibilityManager.current
    LaunchedEffect(state) {
        if (draft.dirty && draft.commit(modules) == state) draft = WorkspaceDraft(state)
    }
    LaunchedEffect(removed) {
        if (removed != null) {
            delay(accessibility?.calculateRecommendedTimeoutMillis(7000L, containsText = true, containsControls = true) ?: 7000L)
            removed = null
        }
    }
    LaunchedEffect(conflict) { resolving = conflict }
    fun report(message: String) = Toast.makeText(context, message, Toast.LENGTH_LONG).show()
    fun edit(next: WorkspaceState) {
        if (!active || operation != null) return
        draft = WorkspaceDraft(baseline, next)
    }
    fun change(next: Workspace) = edit(current.updateCurrent(next))
    fun operate(label: String, work: suspend () -> Unit) {
        if (!active || operation != null) return
        operation = label
        scope.launch {
            try {
                work()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (stillActive) report(when (label) {
                    "保存" -> if (failure is IllegalArgumentException) "方案过大或配置无效，请精简卡片或方案后重试。"
                        else "方案未保存，请检查可用空间后重试。"
                    "读取模板" -> "无法读取模板，请选择有效的工作区 JSON 文件（不超过 64 KB）。"
                    else -> "导出失败，请检查文件访问权限和剩余空间后重试。"
                })
            } finally {
                operation = null
            }
        }
    }
    fun save(close: Boolean) {
        leaving = false
        if (conflict) {
            resolving = true
            return
        }
        if (!dirty) return
        val next = draft.commit(modules)
        operate("保存") {
            if (!onSave(next)) {
                if (stillActive) report("未能保存，草稿仍在。请核对最新方案后重试。")
            } else {
                draft = WorkspaceDraft(next)
                removed = null
                if (stillActive) {
                    if (close) onBack() else report(if (recovery) "已保存，下次正常启动时应用" else "已应用“${next.active.name}”")
                }
            }
        }
    }
    val back: () -> Unit = {
        when {
            operation != null -> report("正在$operation，请稍候。")
            dirty -> leaving = true
            else -> onBack()
        }
    }
    val intercepted = dirty || operation != null || requestedExit
    SideEffect { guardExit(active && intercepted) }
    BackHandler(enabled = active && intercepted, onBack = back)
    LaunchedEffect(active, requestedExit, operation) {
        if (active && requestedExit && operation == null) back()
    }
    fun keepEditing() {
        leaving = false
        if (requestedExit) cancelExit()
    }
    if (active && leaving) WorkspaceDialog("工作区有未保存的改动", ::keepEditing) {
        SettingActionRow(if (conflict) "核对外部改动" else "保存并退出", { save(true) })
        SettingActionRow("继续编辑", ::keepEditing)
        SettingActionRow("放弃更改并退出", { leaving = false; onBack() }, danger = true, trailingText = "放弃")
    }
    if (active && resolving && conflict && !leaving && operation == null) WorkspaceDialog(
        "工作区已在其他地方更改", { resolving = false },
    ) {
        SettingsRow("为避免覆盖，已暂停保存。", subtitle = "可返回检查草稿，或在方案页导出模板。")
        if (state.workspaces.size < WorkspaceState.MAX_WORKSPACES) SettingActionRow(
            "将当前方案保留为副本",
            confirmAction("仅保留“${workspace.name}”？", "将在最新方案中加入这份草稿的副本。其他未保存的更改将放弃。", "保留副本") {
                val copy = workspace.duplicate(state.unusedName(workspace.name))
                draft = WorkspaceDraft(state, WorkspaceState(copy.id, state.workspaces + copy))
                removed = null
            },
        )
        SettingActionRow("加载最新方案", confirmAction("放弃全部草稿？", "将加载最新保存的方案。", "加载") {
            draft = WorkspaceDraft(state)
            removed = null
        })
    }
    InkScaffold("工作区", back, actions = {
        val undo = removed
        if (undo != null && workspace.cards.size < Workspace.MAX_CARDS) TopBarAction("撤销", operation == null) {
            change(undo.restore(workspace))
            removed = null
        }
        TopBarAction(operation ?: if (conflict) "核对" else "保存", active && dirty, busy = operation != null) { save(false) }
    }) { insets ->
        BoxWithConstraints(Modifier.fillMaxSize().pageInteraction(active && operation == null)) {
            val pin = maxHeight >= 500.dp && LocalDensity.current.fontScale < 1.5f
            InkScrollPane(insets, Modifier.pageWidth(), header = {
                Column {
                    if (pin) WorkspacePreview(workspace, modules, section, dirty)
                    SegmentedTextSwitch(
                        listOf("方案", "底栏", "卡片", "动作"), section, { section = it },
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), equalWidth = true,
                    )
                }
            }) { padding ->
                key(section, workspace.id, baseline.workspaces.find { it.id == workspace.id }?.revision) {
                    val scroll = rememberScrollState()
                    Column(Modifier.verticalScroll(scroll).padding(padding).padding(bottom = 24.dp)) {
                        if (!pin) WorkspacePreview(workspace, modules, section, dirty)
                        when (section) {
                            0 -> {
                                if (recovery) WorkspaceHint("本次启动使用默认布局。保存的方案将在下次正常启动时应用。")
                                WorkspacePlans(current, ::edit)
                                WorkspaceTemplates(current, modules, ::operate, ::edit)
                            }
                            2 -> WorkspaceCards(workspace, modules, scroll, padding, ::change) { card ->
                                change(workspace.copy(cards = workspace.cards - card))
                                removed = RemovedWorkspaceCard(card, workspace.cards.indexOf(card))
                                report("已删除${card.label}，可在右上角撤销。")
                            }
                            else -> WorkspaceLinks(workspace, modules, section == 1, scroll, padding, ::change)
                        }
                    }
                }
            }
        }
    }
}
