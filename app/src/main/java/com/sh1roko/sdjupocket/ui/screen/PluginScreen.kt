package com.sh1roko.sdjupocket.ui.screen

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.sh1roko.sdjupocket.extensions.CatalogKind
import com.sh1roko.sdjupocket.extensions.PluginChange
import com.sh1roko.sdjupocket.extensions.PluginState
import com.sh1roko.sdjupocket.ui.component.ActionDialog
import com.sh1roko.sdjupocket.ui.component.AnimatedDetailPage
import com.sh1roko.sdjupocket.ui.component.LoadingHint
import com.sh1roko.sdjupocket.ui.component.SubPageScaffold
import com.sh1roko.sdjupocket.ui.component.TopBarAction
import com.sh1roko.sdjupocket.ui.component.rememberCampusClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal sealed class PluginConfirmation(val title: String, val message: String, val action: String)

internal class PluginPrompt(
    title: String, message: String, action: String, val change: PluginChange,
) : PluginConfirmation(title, message, action)

private class PluginProblem(
    val message: String,
    val retry: PluginDocument? = null,
    val network: PluginRead.Online? = null,
)

private object OpenPluginDocument : ActivityResultContracts.OpenDocument() {
    override fun createIntent(context: Context, input: Array<String>): Intent =
        super.createIntent(context, input).putExtra(Intent.EXTRA_LOCAL_ONLY, true)
}

private enum class ExtensionPanel { Catalog, Versions, AddSource }

@Composable
internal fun PluginScreen(
    state: PluginState,
    applyChange: suspend (PluginChange) -> Unit,
    active: Boolean,
    onBack: () -> Unit,
    onSaving: (Boolean) -> Unit,
    onlyDigest: String? = null,
    overview: PluginOverview? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var section by rememberSaveable { mutableStateOf(state.initialSection()) }
    // Pick a default only once. Removing the last install must not change the active source.
    var communitySlot by rememberSaveable { mutableIntStateOf(state.selectedCommunity(null).slot) }
    val community = state.selectedCommunity(communitySlot)
    var panel by rememberSaveable { mutableStateOf<ExtensionPanel?>(null) }
    var choice by remember(active, state) { mutableStateOf<PluginDocument?>(null) }
    var reading by remember(active, state) { mutableStateOf<PluginRead?>(null) }
    var candidate by remember(active, state) { mutableStateOf<PluginCandidate?>(null) }
    var saving by remember { mutableStateOf(false) }
    // Both the system back handler and every parent swipe container must respect this write.
    if (active && saving) DisposableEffect(Unit) {
        onSaving(true)
        onDispose { onSaving(false) }
    }
    var problem by remember(active, state) { mutableStateOf<PluginProblem?>(null) }
    val available = active && reading == null && choice == null && !saving
    val selected = state.plugins.find { it.pkg.id == selectedId }
    val target = candidate?.page ?: selected?.let { PluginPage.Installed(it.pkg.id) }
    val direct = onlyDigest?.let { digest -> state.plugins.singleOrNull { it.pkg.sha256 == digest } }
    val kind = when {
        onlyDigest != null -> direct?.installKind
        target is PluginPage.Preview -> target.kind
        target is PluginPage.Import -> target.kind
        selected != null -> selected.installKind
        else -> section.source(community)
    }
    val snapshot = (target as? PluginPage.Import)?.snapshot ?: kind?.let { state.directory(it).catalog }
    val managing = panel == ExtensionPanel.Versions
    val clock = rememberCampusClock(active && (snapshot != null || managing), tickMillis = 1_000L)
    val freshSources by remember(state, managing, clock) {
        derivedStateOf<Set<CatalogKind>> {
            if (!managing) emptySet() else {
                val now = clock.value.toEpochMilli()
                CatalogKind.entries.filterTo(mutableSetOf()) { state.directory(it).catalog?.isFresh(now) == true }
            }
        }
    }
    val fresh by remember(snapshot, clock) {
        derivedStateOf { snapshot?.isFresh(clock.value.toEpochMilli()) == true }
    }
    // A renewal in another source must not close this confirmation. Offline rollbacks
    // and embedded restores remain available even when the network index expires.
    var pending by remember(active, state, section, community, panel, overview?.state) { mutableStateOf<PluginConfirmation?>(null) }
    val expired = when (val change = (pending as? PluginPrompt)?.change) {
        is PluginChange.ImportCatalog, is PluginChange.InstallFromCatalog -> !fresh
        is PluginChange.SkipVersion -> if (managing) change.kind !in freshSources else !fresh
        else -> false
    }
    if (expired) LaunchedEffect(pending) {
        pending = null
        Toast.makeText(context, "索引已失效，请先更新目录", Toast.LENGTH_SHORT).show()
    }

    val picker = rememberLauncherForActivityResult(OpenPluginDocument) { uri ->
        // If a recreation discarded the requested mode, never reinterpret a catalog pick as local.
        val document = choice ?: return@rememberLauncherForActivityResult
        choice = null
        if (uri != null && active && !saving && target == null) reading = PluginRead.Picked(document, uri)
    }
    val pick: (PluginDocument) -> Unit = { document ->
        if (available && target == null && choice == null && reading == null) {
            choice = document
            try {
                picker.launch(arrayOf("*/*"))
            } catch (_: Exception) {
                choice = null
                problem = PluginProblem("无法启动文件选择器，请检查系统文件应用。", document)
            }
        }
    }
    val online: (PluginDocument, String) -> Unit = { document, url ->
        if (available && target == null && pending == null && reading == null && choice == null) {
            reading = PluginRead.Online(document, url)
        }
    }
    LaunchedEffect(reading, state, active) {
        val job = reading ?: return@LaunchedEffect
        val remote = job as? PluginRead.Online
        val document = (job as? PluginRead.Picked)?.document ?: remote?.document
        try {
            val result = job.read(context, state)
            if (reading !== job) return@LaunchedEffect
            if (result == null) {
                Toast.makeText(context, "目录已是最新", Toast.LENGTH_SHORT).show()
                return@LaunchedEffect
            }
            val preview = result.page as? PluginPage.Preview
            val current = state.plugins.find { it.pkg.id == preview?.pkg?.id }
            if (preview != null && preview.matchesExample(current)) {
                selectedId = preview.pkg.id
            } else candidate = result
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: IllegalArgumentException) {
            if (reading === job) problem = PluginProblem(failure.message ?: "无法识别扩展，请检查文件。", document, remote)
        } catch (_: Exception) {
            if (reading === job) problem = when {
                remote != null -> PluginProblem("下载未完成，请检查网络后重试。已安装的扩展不受影响。", document, remote)
                job == PluginRead.OfficialBundle -> PluginProblem("无法读取内置组件，请从官方目录获取。")
                document == null -> PluginProblem("暂时无法打开此示例，请尝试其他示例。")
                else -> PluginProblem("无法打开文件，请检查文件权限后重新选择。", document)
            }
        } finally {
            if (reading === job) reading = null
        }
    }
    val back = {
        when {
            saving -> Toast.makeText(context, "正在保存扩展设置，请稍候", Toast.LENGTH_SHORT).show()
            reading != null -> reading = null
            target != null -> {
                candidate = null
                selectedId = null
            }
            panel != null -> panel = null
            else -> onBack()
        }
    }
    val request: (PluginConfirmation) -> Unit = { if (available && pending == null) pending = it }
    if (onlyDigest != null) {
        val item = direct
        if (item == null) {
            if (active && !saving) LaunchedEffect(onlyDigest) { onBack() }
        } else SubPageScaffold("${item.installKind?.itemName ?: "插件"}详情", back) {
            PluginDetails(item, state, available, overview, request, fresh = fresh)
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
                target = panel, isDetail = { it != null }, previousPage = { null }, retainBase = true,
                active = interactive, label = "plugin catalogue", onBack = back,
            ) { view ->
                val source = section.source(community)
                if (view == ExtensionPanel.AddSource) {
                    SubPageScaffold("添加来源", back, Modifier.imePadding()) {
                        state.availableSource?.let { vacant ->
                            CatalogSummary(
                                state, false, reading is PluginRead.Picked, interactive && view == panel,
                                pick, {}, request, vacant, online,
                            )
                        }
                    }
                } else if (view == ExtensionPanel.Versions) {
                    val enabled = interactive && managing && pending == null
                    SubPageScaffold("版本管理", back) {
                        PluginVersions(
                            state, freshSources, reading, enabled, pick, online, request,
                            onSelect = { if (enabled) selectedId = it },
                        )
                    }
                } else if (view == ExtensionPanel.Catalog && source != null) {
                    SubPageScaffold("${source.title}目录", back, Modifier.imePadding()) {
                        CatalogBrowser(
                            state, fresh, reading is PluginRead.Picked, interactive && view == panel, pick, request,
                            kind = source, onOnline = online,
                        )
                    }
                } else {
                    ExtensionScaffold(
                        section, interactive && panel == null && pending == null,
                        onVersions = { panel = ExtensionPanel.Versions },
                        onSection = { section = it }, onBack = back,
                    ) { tab, enabled ->
                        PluginList(
                            state, reading, enabled, fresh && section == tab, pick,
                            section = tab, onOnline = online,
                            community = community,
                            onCommunity = { if (enabled) communitySlot = it.slot },
                            onAddSource = { if (enabled) panel = ExtensionPanel.AddSource },
                            onExample = {
                                if (enabled && choice == null && reading == null) {
                                    reading = PluginRead.Bundled(it)
                                }
                            },
                            onBundle = {
                                if (enabled && choice == null && reading == null) reading = PluginRead.OfficialBundle
                            },
                            onBrowse = { if (enabled && source != null) panel = ExtensionPanel.Catalog },
                            onSelect = { if (enabled) selectedId = it },
                            request = request,
                        )
                    }
                }
            }
            is PluginPage.Import -> SubPageScaffold("导入目录", back) {
                CatalogImportPreview(page.snapshot, state, fresh, interactive, page.kind, page.indexUrl) { title, message, action ->
                    candidate?.takeIf { it.page === page }?.let {
                        val change = PluginChange.ImportCatalog(
                            it.bytes, page.snapshot.fingerprint, page.snapshot.sequence, page.kind, page.indexUrl,
                            reviewedHash = page.snapshot.contentHash,
                        )
                        request(PluginPrompt(title, message, action, change))
                    }
                }
            }
            is PluginPage.Preview -> {
                val current = state.plugins.find { it.pkg.id == page.pkg.id }
                val title = when {
                    page.example != null -> "示例预览"
                    page.bundle != null -> "内置版预览"
                    current == null -> "安装预览"
                    page.switchFrom(current) != null -> "切换来源预览"
                    else -> "升级预览"
                }
                SubPageScaffold(title, back) {
                    PluginInstallPreview(
                        page, current, state, fresh, interactive,
                        onManage = {
                            if (interactive && candidate?.page === page) {
                                selectedId = page.pkg.id
                                candidate = null
                            }
                        },
                    ) { title, message, action ->
                        candidate?.takeIf { it.page === page }?.let {
                            val digest = current?.pkg?.sha256
                            val change = when {
                                page.bundle != null -> PluginChange.InstallBundled(page.bundle, digest)
                                page.entry != null -> PluginChange.InstallFromCatalog(
                                    it.bytes, page.entry, digest, requireNotNull(page.kind), switchFrom = page.switchFrom(current),
                                )
                                else -> PluginChange.Install(it.bytes, digest)
                            }
                            request(PluginPrompt(title, message, action, change))
                        }
                    }
                }
            }
            is PluginPage.Installed -> state.plugins.find { it.pkg.id == page.id }?.let { item ->
                SubPageScaffold("${item.installKind?.itemName ?: "插件"}详情", back) {
                    PluginDetails(
                        item, state, interactive, overview, request, fresh = fresh,
                        onBrowse = { source ->
                            if (interactive) {
                                section = ExtensionSection.forKind(source)
                                if (source.isCommunity) communitySlot = source.slot
                                panel = ExtensionPanel.Catalog
                                selectedId = null
                            }
                        },
                    )
                }
            }
        }
    }

    BackHandler(enabled = active && (saving || reading != null), onBack = back)
    if (!active) return
    (reading as? PluginRead.Online)?.let { job ->
        val cancel = { if (reading === job) reading = null }
        Dialog(onDismissRequest = cancel) {
            Card(modifier = Modifier.fillMaxWidth(), insideMargin = PaddingValues(20.dp)) {
                LoadingHint(if (job.document is PluginDocument.Index) "正在检查目录" else "正在下载并校验安装包")
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TopBarAction("取消", onClick = cancel)
                }
            }
        }
    }
    problem?.let { issue ->
        val mode = issue.retry?.takeIf {
            it !is PluginDocument.Archive || (if (managing) it.kind in freshSources else fresh)
        }
        PluginError(issue.message, issue.network != null, onDismiss = { problem = null }, retry = mode?.let { document ->
            {
                if (problem === issue) {
                    problem = null
                    if (issue.network != null) online(document, issue.network.indexUrl) else pick(document)
                }
            }
        })
    }
    pending?.takeUnless { expired }?.let { prompt ->
        ActionDialog(prompt.title, prompt.message, prompt.action, onDismiss = { pending = null }, enabled = available) {
            if (saving || pending !== prompt) return@ActionDialog
            pending = null
            saving = true
            val installId = (target as? PluginPage.Preview)?.pkg?.id
            scope.launch {
                try {
                    if (prompt is PlacementPrompt) {
                        val home = requireNotNull(overview) { "当前工作区暂不可用。" }
                        val next = prompt.applyTo(home.state, home.surface)
                        val saved = try {
                            home.save(next)
                        } catch (_: IllegalArgumentException) {
                            problem = PluginProblem("工作区配置过大或无效，请在工作区精简卡片或设置后重试。")
                            return@launch
                        }
                        require(saved) { "插件或方案已变化，请重新确认。" }
                        return@launch
                    }
                    check(prompt is PluginPrompt)
                    applyChange(prompt.change)
                    when (prompt.change) {
                        is PluginChange.Install, is PluginChange.InstallFromCatalog, is PluginChange.InstallBundled -> {
                            selectedId = installId
                            candidate = null
                        }
                        is PluginChange.ImportCatalog -> {
                            if (!managing) {
                                val imported = prompt.change.kind
                                if (imported.isCommunity) communitySlot = imported.slot
                                panel = ExtensionPanel.Catalog
                            }
                            candidate = null
                        }
                        is PluginChange.Remove -> selectedId = null
                        is PluginChange.ForgetDirectory, PluginChange.ForgetCatalog -> {
                            communitySlot = state.communitySources.firstOrNull { it != community }?.slot
                                ?: CatalogKind.Community.slot
                            panel = null
                        }
                        else -> Unit
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: IllegalArgumentException) {
                    problem = PluginProblem(failure.message ?: "扩展设置未保存，请核对当前状态后重试。")
                } catch (_: Exception) {
                    problem = PluginProblem("扩展设置未保存，请检查剩余空间后重试。")
                } finally {
                    saving = false
                }
            }
        }
    }
}

@Composable
private fun PluginError(message: String, remote: Boolean, onDismiss: () -> Unit, retry: (() -> Unit)?) {
    Dialog(onDismissRequest = onDismiss) {
        Card(modifier = Modifier.fillMaxWidth(), insideMargin = PaddingValues(20.dp)) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                Text("操作未完成", style = MiuixTheme.textStyles.title3)
                Text(message, modifier = Modifier.padding(top = 12.dp), style = MiuixTheme.textStyles.body2)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TopBarAction(if (retry == null) "知道了" else "取消", onClick = onDismiss)
                if (retry != null) TopBarAction(if (remote) "重试" else "重新选择", onClick = retry)
            }
        }
    }
}
