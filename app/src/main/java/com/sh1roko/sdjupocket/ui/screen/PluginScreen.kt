package com.sh1roko.sdjupocket.ui.screen

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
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
import com.sh1roko.sdjupocket.ui.component.rememberCampusClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal class PluginPrompt(val title: String, val message: String, val action: String, val change: PluginChange)

private class PluginRead(val document: PluginDocument, val uri: Uri)

private object OpenPluginDocument : ActivityResultContracts.OpenDocument() {
    override fun createIntent(context: Context, input: Array<String>): Intent =
        super.createIntent(context, input).putExtra(Intent.EXTRA_LOCAL_ONLY, true)
}

@Composable
internal fun PluginScreen(
    state: PluginState,
    applyChange: suspend (PluginChange) -> Unit,
    active: Boolean,
    onBack: () -> Unit,
    onSaving: (Boolean) -> Unit,
    onlyPluginId: String? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var browsing by rememberSaveable { mutableStateOf(false) }
    var choice by remember(active, state) { mutableStateOf<PluginDocument?>(null) }
    var reading by remember(active, state) { mutableStateOf<PluginRead?>(null) }
    var candidate by remember(active, state) { mutableStateOf<PluginCandidate?>(null) }
    var saving by remember { mutableStateOf(false) }
    // Both the system back handler and every parent swipe container must respect this write.
    if (active && saving) DisposableEffect(Unit) {
        onSaving(true)
        onDispose { onSaving(false) }
    }
    var error by remember(active) { mutableStateOf<String?>(null) }
    val available = active && reading == null && choice == null && !saving
    val selected = state.plugins.find { it.pkg.id == selectedId }
    val target = candidate?.page ?: selected?.let { PluginPage.Installed(it.pkg.id) }
    val snapshot = (target as? PluginPage.Import)?.snapshot ?: state.catalog
    val clock = rememberCampusClock(active && snapshot != null, tickMillis = 1_000L)
    val fresh by remember(snapshot, clock) {
        derivedStateOf { snapshot?.isFresh(clock.value.toEpochMilli()) == true }
    }
    // Never carry a confirmation across a concurrent package change or catalogue expiry.
    var pending by remember(active, state, fresh) { mutableStateOf<PluginPrompt?>(null) }

    val picker = rememberLauncherForActivityResult(OpenPluginDocument) { uri ->
        // If a recreation discarded the requested mode, never reinterpret a signed pick as local.
        val document = choice ?: return@rememberLauncherForActivityResult
        choice = null
        if (uri != null && active && !saving && target == null) reading = PluginRead(document, uri)
    }
    val pick: (PluginDocument) -> Unit = { document ->
        if (available && target == null && choice == null) {
            choice = document
            try {
                picker.launch(arrayOf("*/*"))
            } catch (_: Exception) {
                choice = null
                error = "无法启动文件选择器，请检查系统文件应用。"
            }
        }
    }
    LaunchedEffect(reading) {
        val job = reading ?: return@LaunchedEffect
        try {
            candidate = readPluginDocument(context.contentResolver, job.uri, job.document, state)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: IllegalArgumentException) {
            error = failure.message ?: "无法识别文件，请重新选择。"
        } catch (_: Exception) {
            error = "无法打开文件，请检查文件权限后重新选择。"
        }
        reading = null
    }
    val back = {
        when {
            saving -> Toast.makeText(context, "正在保存插件设置，请稍候", Toast.LENGTH_SHORT).show()
            reading != null -> reading = null
            target != null -> {
                candidate = null
                selectedId = null
            }
            browsing -> browsing = false
            else -> onBack()
        }
    }
    val request: (PluginPrompt) -> Unit = { if (available && pending == null) pending = it }
    if (onlyPluginId != null) {
        val item = state.plugins.find { it.pkg.id == onlyPluginId }
        if (item == null) {
            if (active && !saving) LaunchedEffect(onlyPluginId) { onBack() }
        } else SubPageScaffold("插件详情", back) {
            PluginDetails(item, state, available, request)
        }
    } else AnimatedDetailPage(
        target = target,
        contentKey = {
            when (it) {
                null -> null
                is PluginPage.Installed -> it.id
                is PluginPage.Import -> "catalogue"
                is PluginPage.Preview -> "preview"
            }
        },
        isDetail = { it != null },
        label = "plugin management",
        active = active && !saving,
        retainBase = true,
        previousPage = { null },
        onBack = back,
    ) { page ->
        val interactive = available && page == target
        when (page) {
            null -> AnimatedDetailPage(
                target = browsing, isDetail = { it }, previousPage = { false }, retainBase = true,
                active = interactive, label = "plugin catalogue", onBack = back,
            ) { catalog ->
                if (catalog) {
                    SubPageScaffold("第三方离线目录", back, Modifier.imePadding()) {
                        CatalogBrowser(state, fresh, reading != null, interactive && browsing, pick, request)
                    }
                } else {
                    SubPageScaffold("插件管理", back) {
                        PluginList(
                            state, reading?.document, interactive && !browsing, fresh, pick,
                            onBrowse = { if (interactive) browsing = true },
                            onSelect = { if (interactive) selectedId = it },
                            request = request,
                        )
                    }
                }
            }
            is PluginPage.Import -> SubPageScaffold("导入目录", back) {
                CatalogImportPreview(page.snapshot, state, fresh, interactive) { title, message, action ->
                    candidate?.takeIf { it.page === page }?.let {
                        val change = PluginChange.ImportCatalog(it.bytes, page.snapshot.fingerprint, page.snapshot.sequence)
                        request(PluginPrompt(title, message, action, change))
                    }
                }
            }
            is PluginPage.Preview -> {
                val current = state.plugins.find { it.pkg.id == page.pkg.id }
                SubPageScaffold(if (current == null) "安装预览" else "升级预览", back) {
                    PluginInstallPreview(
                        page.pkg, current, page.pkg.id in state.quarantined, page.entry, fresh, interactive,
                    ) { title, message, action ->
                        candidate?.takeIf { it.page === page }?.let {
                            val digest = current?.pkg?.sha256
                            val change = if (page.entry == null) PluginChange.Install(it.bytes, digest)
                            else PluginChange.InstallFromCatalog(it.bytes, page.entry, digest)
                            request(PluginPrompt(title, message, action, change))
                        }
                    }
                }
            }
            is PluginPage.Installed -> SubPageScaffold("插件详情", back) {
                state.plugins.find { it.pkg.id == page.id }?.let {
                    PluginDetails(it, state, interactive, request)
                }
            }
        }
    }

    BackHandler(enabled = active && (saving || reading != null), onBack = back)
    if (!active) return
    error?.let { PluginError(it) { error = null } }
    pending?.let { prompt ->
        ActionDialog(prompt.title, prompt.message, prompt.action, onDismiss = { pending = null }, enabled = available) {
            if (saving || pending !== prompt) return@ActionDialog
            pending = null
            saving = true
            val installId = (target as? PluginPage.Preview)?.pkg?.id
            scope.launch {
                try {
                    applyChange(prompt.change)
                    when (prompt.change) {
                        is PluginChange.Install, is PluginChange.InstallFromCatalog -> {
                            selectedId = installId
                            candidate = null
                        }
                        is PluginChange.ImportCatalog -> {
                            browsing = true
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
    reading: PluginDocument?,
    interactive: Boolean,
    fresh: Boolean,
    pick: (PluginDocument) -> Unit,
    onBrowse: () -> Unit,
    onSelect: (String) -> Unit,
    request: (PluginPrompt) -> Unit,
) {
    SettingsSection("插件管理 · 仅当前账号") {
        if (reading == PluginDocument.Local) {
            SettingsRow("正在检查插件包…", modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        } else {
            SettingNavRow("从文件安装", subtitle = "手动导入 .sdplugin，发布者身份未经验证。支持离线卡片和页面。") {
                if (interactive) pick(PluginDocument.Local)
            }
        }
        SettingsRowDivider()
        SettingSwitchRow(
            "暂停全部插件", checked = state.paused, enabled = interactive,
            subtitle = if (state.paused) "已暂停，可逐个检查或移除插件。内置模块仍可用。" else "保留启用状态和授权，暂时隐藏全部插件卡片、页面和快捷动作。",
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
    SettingsSection("已安装 · ${state.plugins.size}") {
        if (state.plugins.isEmpty()) SettingsRow("尚未安装插件", subtitle = "安装后默认不启用，你可以随时更改授权。")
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
            val origin = if (plugin.channel == null) "手动安装" else "第三方目录 · ${channelName(plugin.channel)}"
            SettingNavRow(plugin.pkg.name, "$origin\n${plugin.pkg.id} · ${plugin.pkg.version}", status) { onSelect(plugin.pkg.id) }
        }
    }
    CatalogSummary(state, fresh, reading == PluginDocument.Index, interactive, pick, onBrowse, request)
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
