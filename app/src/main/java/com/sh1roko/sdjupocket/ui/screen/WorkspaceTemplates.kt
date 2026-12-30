package com.sh1roko.sdjupocket.ui.screen

import android.content.ContentResolver
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import com.sh1roko.sdjupocket.modules.ModuleSnapshot
import com.sh1roko.sdjupocket.ui.component.*
import com.sh1roko.sdjupocket.workspace.Workspace
import com.sh1roko.sdjupocket.workspace.WorkspaceCodec
import com.sh1roko.sdjupocket.workspace.WorkspaceState
import java.io.InputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Don't trust a provider's size, extension or MIME type. Stop before parsing oversized input. */
internal fun InputStream.readWorkspaceTemplate(): Workspace {
    val buffer = ByteArray(WorkspaceCodec.MAX_TEMPLATE_BYTES + 1)
    var used = 0
    while (used < buffer.size) {
        val count = read(buffer, used, buffer.size - used)
        if (count < 0) break
        require(count > 0)
        used += count
    }
    require(used < buffer.size)
    return WorkspaceCodec.importTemplate(buffer.decodeToString(endIndex = used, throwOnInvalidSequence = true))
}

@Composable
internal fun WorkspaceTemplates(
    state: WorkspaceState,
    modules: ModuleSnapshot,
    runOperation: (String, suspend () -> Unit) -> Unit,
    change: (WorkspaceState) -> Unit,
) {
    val context = LocalContext.current
    val resolver = context.contentResolver
    val current = state.active
    var preview by remember { mutableStateOf<Workspace?>(null) }
    // Save only the exact sanitized payload the user chose, never a URI grant or a private snapshot.
    var payload by rememberSaveable { mutableStateOf<String?>(null) }
    fun report(text: String) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val bytes = payload?.toByteArray()
        payload = null
        if (uri != null && bytes != null) runOperation("导出模板") {
            withContext(Dispatchers.IO) {
                require(uri.scheme == ContentResolver.SCHEME_CONTENT)
                requireNotNull(resolver.openOutputStream(uri, "wt")).use { it.write(bytes) }
            }
            report("工作区模板已导出")
        }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runOperation("读取模板") {
            preview = withContext(Dispatchers.IO) {
                require(uri.scheme == ContentResolver.SCHEME_CONTENT)
                requireNotNull(resolver.openInputStream(uri)).use { it.readWorkspaceTemplate() }
            }
        }
    }
    SettingsSection("共享模板") {
        SettingNavRow("导出模板", "公开文件，仅含方案名称、布局、卡片宽度和内置卡片设置。底栏动作、文件夹、卡片展示组件选择、插件设置和备注不会导出。分享前请检查名称。") {
            try {
                payload = WorkspaceCodec.exportTemplate(current)
                create.launch("SDJUPocket-workspace.json")
            } catch (_: Exception) {
                payload = null
                report("无法导出模板，请检查方案和系统文件选择器。")
            }
        }
        SettingsRowDivider()
        SettingNavRow("导入模板", "先预览内容，再创建副本或替换当前方案。") {
            try {
                open.launch(arrayOf("*/*"))
            } catch (_: Exception) {
                report("无法打开文件选择器，请检查系统文件应用。")
            }
        }
    }
    preview?.let { incoming ->
        WorkspaceDialog("导入“${incoming.name}”", { preview = null }) {
            val plugins = LocalPlugins.current
            val missing = incoming.missing(modules, plugins.cards.keys, plugins.pages.keys)
            val start = incoming.safeStart(modules)
            val next = incoming.copy(start = incoming.savedStart(modules))
            SettingsRow("底栏 · 从${workspaceLabel(start)}进入", subtitle = incoming.tabs.joinToString("、", transform = ::workspaceLabel))
            if (start != next.start) SettingsRow("保留起始页“${workspaceLabel(next.start)}”", subtitle = "本校暂未提供，切回支持的学校后自动恢复。")
            SettingsRow("新增 ${incoming.cards.size} 张独立卡片", subtitle = incoming.cards.joinToString("、") {
                it.label + it.width.suffix + if (!it.visible) "（隐藏）" else ""
            })
            SettingsRow("快捷动作", subtitle = incoming.actions.joinToString("、", transform = plugins::actionLabel).ifEmpty { "无" })
            if (missing.isNotEmpty()) SettingsRow(
                "暂不可用 · 保留位置", subtitle = missing.joinToString("、", transform = ::workspaceLabel),
            )
            SettingsRow("仅修改草稿，点保存后生效", subtitle = "不会安装组件、授予权限或执行动作。")
            if (state.workspaces.size < WorkspaceState.MAX_WORKSPACES) {
                SettingActionRow("创建副本", {
                    val copy = next.copy(name = state.unusedName(next.name))
                    change(WorkspaceState(copy.id, state.workspaces + copy))
                    preview = null
                }, trailingText = "创建")
            } else SettingsRow("方案已满，删除其他方案后可创建副本。")
            SettingActionRow(
                "替换“${current.name}”", danger = true, trailingText = "替换",
                onClick = confirmAction(
                    "替换当前方案？", "原方案的名称、底栏、卡片和快捷动作将被替换，卡片展示组件选择、插件设置和备注会清除。其他方案不受影响。", "替换",
                ) {
                    val name = if (next.name == current.name) next.name else state.unusedName(next.name)
                    change(state.updateCurrent(next.copy(id = current.id, name = name, revision = current.revision)))
                    preview = null
                },
            )
        }
    }
}
