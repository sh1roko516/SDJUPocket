package com.sh1roko.sdjupocket.ui.screen

import android.content.ContentResolver
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.sh1roko.sdjupocket.extensions.PluginChange
import com.sh1roko.sdjupocket.extensions.PluginCodec
import com.sh1roko.sdjupocket.extensions.PluginPackage
import com.sh1roko.sdjupocket.extensions.PluginState
import com.sh1roko.sdjupocket.ui.component.ActionDialog
import com.sh1roko.sdjupocket.ui.component.AnimatedDetailPage
import com.sh1roko.sdjupocket.ui.component.SettingNavRow
import com.sh1roko.sdjupocket.ui.component.SettingSwitchRow
import com.sh1roko.sdjupocket.ui.component.SettingsRow
import com.sh1roko.sdjupocket.ui.component.SettingsRowDivider
import com.sh1roko.sdjupocket.ui.component.SettingsSection
import com.sh1roko.sdjupocket.ui.component.SubPageScaffold
import com.sh1roko.sdjupocket.ui.component.TopBarAction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal class PluginPrompt(val title: String, val message: String, val action: String, val change: PluginChange)

// Only a selected installation ID is saveable. Keep picked bytes out of navigation keys and saved state.
private class Candidate(val pkg: PluginPackage, val bytes: ByteArray)
private data class PluginPage(val pkg: PluginPackage, val preview: Boolean)

private suspend fun readCandidate(resolver: ContentResolver, uri: Uri): Candidate = withContext(Dispatchers.IO) {
    require(uri.scheme == ContentResolver.SCHEME_CONTENT) { "请通过系统文件选择器打开插件包" }
    val bytes = try {
        resolver.openInputStream(uri)?.use(PluginCodec::read)
    } catch (_: IllegalArgumentException) {
        // A document provider can include its URI or local path in an exception.
        null
    } ?: throw IllegalArgumentException("无法读取插件包，请检查文件可用且未超过 4 MiB。")
    Candidate(PluginCodec.parse(bytes), bytes)
}

@Composable
internal fun PluginScreen(
    state: PluginState,
    applyChange: suspend (PluginChange) -> Unit,
    active: Boolean,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var candidate by remember { mutableStateOf<Candidate?>(null) }
    var reading by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    // Discard a confirmation if another window has changed the installed package or its permissions.
    var pending by remember(active, state) { mutableStateOf<PluginPrompt?>(null) }
    val available = active && !reading && !saving
    val selected = state.plugins.find { it.pkg.id == selectedId }
    val target = candidate?.let { PluginPage(it.pkg, true) } ?: selected?.let { PluginPage(it.pkg, false) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null || !available || target != null) return@rememberLauncherForActivityResult
        reading = true
        scope.launch {
            try {
                candidate = readCandidate(context.contentResolver, uri)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: IllegalArgumentException) {
                error = failure.message ?: "无法识别此插件包，请重新选择文件。"
            } catch (_: Exception) {
                error = "无法打开插件包，请检查文件权限后重新选择。"
            } finally {
                reading = false
            }
        }
    }
    val back = {
        when {
            saving -> Toast.makeText(context, "正在保存插件设置，请稍候", Toast.LENGTH_SHORT).show()
            target != null -> {
                candidate = null
                selectedId = null
            }
            else -> onBack()
        }
    }
    val request: (PluginPrompt) -> Unit = { if (available && pending == null) pending = it }
    AnimatedDetailPage(
        target = target,
        contentKey = { it?.let { page -> if (page.preview) "preview" else page.pkg.id } },
        isDetail = { it != null },
        label = "plugin management",
        active = active && !saving,
        retainBase = true,
        previousPage = { null },
        onBack = back,
    ) { page ->
        val interactive = available && page == target
        if (page == null) {
            SubPageScaffold("插件管理", back) {
                PluginList(
                    state, reading, interactive,
                    onPick = {
                        if (interactive) {
                            try {
                                picker.launch(arrayOf("*/*"))
                            } catch (_: Exception) {
                                error = "无法启动文件选择器，请检查系统文件应用。"
                            }
                        }
                    },
                    onSelect = { if (interactive) selectedId = it },
                    request = request,
                )
            }
        } else if (page.preview) {
            val current = state.plugins.find { it.pkg.id == page.pkg.id }
            SubPageScaffold(if (current == null) "安装预览" else "升级预览", back) {
                PluginInstallPreview(
                    page.pkg, current?.pkg, page.pkg.id in state.quarantined, interactive,
                ) { title, message, action ->
                    candidate?.takeIf { it.pkg === page.pkg }?.let {
                        request(PluginPrompt(title, message, action, PluginChange.Install(it.bytes, current?.pkg?.sha256)))
                    }
                }
            }
        } else {
            SubPageScaffold("插件详情", back) {
                state.plugins.find { it.pkg.id == page.pkg.id }?.let {
                    PluginDetails(it, state.paused, interactive, request)
                }
            }
        }
    }

    BackHandler(enabled = active && saving, onBack = back)
    if (!active) return
    error?.let { PluginError(it) { error = null } }
    pending?.let { prompt ->
        ActionDialog(prompt.title, prompt.message, prompt.action, onDismiss = { pending = null }, enabled = available) {
            if (saving || pending !== prompt) return@ActionDialog
            pending = null
            saving = true
            scope.launch {
                try {
                    applyChange(prompt.change)
                    when (prompt.change) {
                        is PluginChange.Install -> {
                            selectedId = candidate?.pkg?.id
                            candidate = null
                        }
                        is PluginChange.Remove -> selectedId = null
                        else -> Unit
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: IllegalArgumentException) {
                    error = failure.message ?: "插件设置未保存，请核对当前状态后重试。"
                } catch (_: Exception) {
                    error = "插件设置未保存，请检查剩余空间后重试。"
                } finally {
                    saving = false
                }
            }
        }
    }
}

@Composable
private fun PluginList(
    state: PluginState,
    reading: Boolean,
    interactive: Boolean,
    onPick: () -> Unit,
    onSelect: (String) -> Unit,
    request: (PluginPrompt) -> Unit,
) {
    SettingsSection("本地插件 · 仅当前账号") {
        if (reading) {
            SettingsRow("正在检查插件包…", modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        } else {
            SettingNavRow("从文件安装", subtitle = "选择 .sdplugin 文件，先预览再安装。仅支持离线卡片。", onClick = onPick)
        }
        SettingsRowDivider()
        SettingSwitchRow(
            "暂停全部插件", checked = state.paused, enabled = interactive,
            subtitle = if (state.paused) "已暂停，可逐个检查或移除插件。内置模块仍可用。" else "保留启用状态和授权，暂时隐藏全部插件卡片。",
            onCheckedChange = { pause ->
                val action = if (pause) "暂停" else "恢复"
                request(PluginPrompt(
                    "${action}全部插件？",
                    if (pause) "所有插件将停止显示数据。恢复时会沿用原有授权和启用状态。"
                    else "已启用的插件将按原有授权重新显示卡片。未启用和已隔离的插件会继续停用。",
                    action, PluginChange.Pause(pause),
                ))
            },
        )
    }
    SettingsSection("已安装 · ${state.plugins.size}") {
        if (state.plugins.isEmpty()) SettingsRow("尚未安装插件", subtitle = "安装后默认不启用，你可以随时更改授权。")
        state.plugins.forEachIndexed { index, plugin ->
            if (index > 0) SettingsRowDivider()
            val status = when {
                !plugin.enabled -> "未启用"
                state.paused -> "已暂停"
                plugin.pkg.permissions.isNotEmpty() && !plugin.granted -> "待授权"
                else -> "已启用"
            }
            SettingNavRow(plugin.pkg.name, "${plugin.pkg.id} · ${plugin.pkg.version}", status) { onSelect(plugin.pkg.id) }
        }
    }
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
private fun PluginError(message: String, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        Card(modifier = Modifier.fillMaxWidth(), insideMargin = PaddingValues(20.dp)) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                Text("操作未完成", style = MiuixTheme.textStyles.title3)
                Text(message, modifier = Modifier.padding(top = 12.dp), style = MiuixTheme.textStyles.body2)
            }
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
                TopBarAction("知道了", onClick = onDismiss)
            }
        }
    }
}
