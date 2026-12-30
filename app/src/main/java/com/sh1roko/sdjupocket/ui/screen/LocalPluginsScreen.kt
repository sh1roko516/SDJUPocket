package com.sh1roko.sdjupocket.ui.screen

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.sh1roko.sdjupocket.extensions.*
import com.sh1roko.sdjupocket.localmode.LocalPluginSnapshot
import com.sh1roko.sdjupocket.localmode.LocalPluginStore
import com.sh1roko.sdjupocket.localmode.localOnly
import com.sh1roko.sdjupocket.ui.component.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Text

private object LocalFilePicker : ActivityResultContracts.OpenDocument() {
    override fun createIntent(context: Context, input: Array<String>): Intent =
        super.createIntent(context, input).putExtra(Intent.EXTRA_LOCAL_ONLY, true)
}

/** Pending reads and writes belong to this composition, never to the sign-in flow. */
private class LocalExtensions(private val context: Context, private val scope: CoroutineScope) {
    private val store get() = LocalPluginStore.get(context)
    var busy by mutableStateOf(false)
        private set
    var snapshot by mutableStateOf<LocalPluginSnapshot?>(null)
        private set
    var unavailable by mutableStateOf(false)
        private set

    suspend fun observe() {
        unavailable = false
        try {
            withContext(Dispatchers.IO) { store.observe() }.collect { snapshot = it }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            unavailable = true
        }
    }

    fun run(action: suspend LocalPluginStore.() -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) { store.action() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                val message = (failure as? IllegalArgumentException)?.message
                    ?: "本地扩展操作失败，请检查文件或存储空间后重试"
                Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            } finally {
                busy = false
            }
        }
    }
}

@Composable
private fun rememberLocalExtensions(): LocalExtensions {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val model = remember(context, scope) { LocalExtensions(context, scope) }
    LaunchedEffect(model) { model.observe() }
    return model
}

@Composable
internal fun LocalPluginsScreen(back: () -> Unit) {
    val model = rememberLocalExtensions()
    val snapshot = model.snapshot
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    if (retry > 0) LaunchedEffect(retry) { model.observe() }
    val item = snapshot?.state?.plugins?.find { it.pkg.id == selected }
    val up = {
        if (!model.busy) {
            if (item == null) back() else selected = null
        }
    }
    BackHandler(enabled = item != null || model.busy, onBack = up)
    key(item?.pkg?.sha256) {
        SubPageScaffold(if (item == null) "本地扩展" else "扩展详情", up) {
            when {
                model.unavailable -> SettingsSection("扩展暂不可用") {
                    SettingActionRow("重新加载", { retry++ })
                }
                snapshot == null -> WorkspaceHint("正在读取本地扩展…")
                item == null -> LocalExtensionList(model, snapshot) { selected = it }
                else -> LocalExtensionDetails(model, snapshot, item)
            }
        }
    }
}

@Composable
private fun LocalExtensionList(model: LocalExtensions, snapshot: LocalPluginSnapshot, select: (String) -> Unit) {
    val context = LocalContext.current.applicationContext
    val state = snapshot.state
    var pending by remember(snapshot) { mutableStateOf<PluginCandidate?>(null) }
    var picking by rememberSaveable { mutableStateOf(false) }
    fun preview(read: PluginRead) {
        model.run {
            val result = requireNotNull(read.read(context, state))
            val pkg = (result.page as PluginPage.Preview).pkg
            require(pkg.permissions.isEmpty()) { "此插件需要校园数据，请登录校园账号后在扩展管理中安装" }
            require(state.plugins.none { it.pkg.id == pkg.id } && pkg.id !in state.quarantined) {
                "同标识插件已存在，请先移除原插件"
            }
            withContext(Dispatchers.Main) { pending = result }
        }
    }
    val picker = rememberLauncherForActivityResult(LocalFilePicker) { uri ->
        if (picking && uri != null) preview(PluginRead.Picked(PluginDocument.Local, uri))
        picking = false
    }
    SettingsSection("仅保存在此设备，不随校园账号同步") {
        SettingNavRow("从文件安装", "仅接受不请求任何权限的离线 .sdplugin 文件") {
            if (!picking && !model.busy) {
                picking = true
                try {
                    picker.launch(arrayOf("*/*"))
                } catch (_: Exception) {
                    picking = false
                    Toast.makeText(context, "无法打开系统文件选择器", Toast.LENGTH_SHORT).show()
                }
            }
        }
        if (state.plugins.none { it.pkg.id == "community.quicknote" }) {
            SettingsRowDivider()
            SettingNavRow(PluginExample.Note.title, "内置示例 · 在本地概览记一条备忘") {
                if (!picking) preview(PluginRead.Bundled(PluginExample.Note))
            }
        }
    }
    if (model.busy) WorkspaceHint("正在处理扩展…")
    if (state.plugins.isNotEmpty()) SettingsSection("已安装 · ${snapshot.enabled.size} 个已启用") {
        state.plugins.forEachIndexed { index, item ->
            if (index > 0) SettingsRowDivider()
            val label = when {
                !item.localOnly() || item.pkg.id in snapshot.damaged -> "不可用"
                item.enabled -> "已启用"
                else -> "已停用"
            }
            SettingNavRow(item.pkg.name, "${item.pkg.id} · ${item.pkg.version}", label) {
                if (!model.busy) select(item.pkg.id)
            }
        }
    }
    if (state.quarantined.isNotEmpty()) SettingsSection("文件损坏或不兼容 · 已隔离") {
        for (id in state.quarantined) key(id) {
            SettingsRow(id, trailing = {
                TopBarAction("移除", enabled = !model.busy, onClick = confirmAction(
                    "移除隔离项？", "将从此设备移除 $id 和对应设置。", "移除",
                ) { model.run { remove(snapshot, id) } })
            })
        }
    }
    pending?.let { result ->
        val page = result.page as PluginPage.Preview
        val pkg = page.pkg
        WorkspaceDialog("安装本地扩展", { pending = null }, footer = {
            Button(modifier = Modifier.fillMaxWidth().padding(8.dp), enabled = !model.busy, onClick = {
                pending = null
                model.run { install(snapshot, pkg, result.bytes) }
            }) { Text("安装并启用") }
        }) {
            SettingsRow(pkg.name, subtitle = "${pkg.id} · ${pkg.version}")
            if (page.example != null) WorkspaceHint("应用内置示例，无需联网或读取校园数据。")
            else {
                WorkspaceHint("本地文件未验签，声明来源「${pkg.source}」由作者填写。请只安装可信文件。")
                SettingsRow("SHA-256", subtitle = pkg.sha256)
            }
            TableMappingInfo(pkg, localMode = true)
            if (pkg.cards.isNotEmpty()) SettingsRow("卡片预览", subtitle = "不读取校园数据，不获取任何权限。")
            pkg.cards.forEach { card ->
                SettingsRowDivider()
                SettingsRow(pkg.cardTitle(card))
                PluginCardPreview(pkg, card)
            }
        }
    }
}

@Composable
private fun LocalExtensionDetails(model: LocalExtensions, snapshot: LocalPluginSnapshot, item: InstalledPlugin) {
    val pkg = item.pkg
    val ready = item.localOnly() && pkg.id !in snapshot.damaged
    SettingsSection("本地安装") {
        SettingsRow(pkg.name, subtitle = "${pkg.id} · ${pkg.version}")
        SettingsRowDivider()
        if (!ready) SettingsRow("设置损坏或扩展不兼容", subtitle = "已停止展示。移除后可从可信来源重新安装。")
        else SettingSwitchRow(
            "启用扩展", item.enabled, { model.run { enable(snapshot, pkg.id, it) } },
            subtitle = if (pkg.cards.isEmpty()) "停用不移除已导入的记录。" else "停用会隐藏本地概览中的卡片，保留设置和便签。",
            enabled = !model.busy,
        )
    }
    if (pkg.tableMappings.isNotEmpty()) SettingsSection("表格导入模板") { TableMappingInfo(pkg, localMode = true) }
    if (item in snapshot.enabled && pkg.cards.isNotEmpty()) {
        var page by remember { mutableStateOf<PluginPageSpec?>(null) }
        if (pkg.pages.isNotEmpty()) SettingsSection("扩展页面") {
            for (spec in pkg.pages) SettingNavRow(pkg.pageTitle(spec)) { page = spec }
        }
        page?.let { LocalExtensionPage(model, snapshot, item, it) { page = null } }
        WorkspaceHint("本地概览最多展示三张扩展卡片。设置在本地概览和扩展页面之间共享。")
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            for (card in pkg.cards) LocalExtensionCard(model, snapshot, item, card) { page = it }
        }
    }
    SettingsSection("管理") {
        SettingActionRow("移除扩展", confirmAction(
            "移除扩展？", "将删除此设备上「${pkg.name}」的本地安装、卡片设置和便签。", "移除",
        ) { model.run { remove(snapshot, pkg.id) } }, danger = true)
    }
}

@Composable
internal fun LocalPluginCards(onManage: () -> Unit) {
    val model = rememberLocalExtensions()
    val snapshot = model.snapshot ?: return
    var remaining = 3
    for (item in snapshot.enabled) key(item.pkg.sha256) {
        var page by remember { mutableStateOf<PluginPageSpec?>(null) }
        page?.let { LocalExtensionPage(model, snapshot, item, it) { page = null } }
        for (card in item.pkg.cards.take(remaining)) {
            LocalExtensionCard(model, snapshot, item, card, onManage) { page = it }
            remaining--
        }
    }
}

@Composable
private fun LocalExtensionPage(
    model: LocalExtensions, snapshot: LocalPluginSnapshot, item: InstalledPlugin,
    page: PluginPageSpec, close: () -> Unit,
) {
    WorkspaceDialog(item.pkg.pageTitle(page), close) {
        for (id in page.cardIds) {
            LocalExtensionCard(model, snapshot, item, item.pkg.cards.single { it.id == id }) {}
        }
    }
}

@Composable
private fun LocalExtensionCard(
    model: LocalExtensions, snapshot: LocalPluginSnapshot, item: InstalledPlugin, card: PluginCard,
    manage: (() -> Unit)? = null, open: (PluginPageSpec) -> Unit,
): Unit = key(card.id) {
    val saved = snapshot.settings[card.id]
    val binding = remember(item, card, saved) { CardBinding(item, card).configured(saved) }
    var editing by remember(snapshot) { mutableStateOf(false) }
    PluginSummary(
        binding, PluginValues(null, null, null), onExams = null, onManage = manage,
        onSettings = if (card.settings == null) null else ({ if (!model.busy) editing = true }),
        onPage = open,
    )
    if (editing) PluginSettingsDialog(
        binding, saved,
        PluginEditorKey("device", "local", snapshot.state.revision, null, card.id, card.id, item.settingsOrigin),
        "仅保存在本机的本地模式中", saving = model.busy,
        onDismiss = { editing = false },
    ) { selection -> model.run { configure(snapshot, card.id, selection) } }
}
