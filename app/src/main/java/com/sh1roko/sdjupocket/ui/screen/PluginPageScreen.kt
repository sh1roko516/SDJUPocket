package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.sh1roko.sdjupocket.extensions.PluginChange
import com.sh1roko.sdjupocket.extensions.PluginState
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleSnapshot
import com.sh1roko.sdjupocket.ui.component.AnimatedDetailPage
import com.sh1roko.sdjupocket.ui.component.InkScaffold
import com.sh1roko.sdjupocket.ui.component.RefreshAction
import com.sh1roko.sdjupocket.ui.component.SettingNavRow
import com.sh1roko.sdjupocket.ui.component.SettingsRow
import com.sh1roko.sdjupocket.ui.component.SettingsSection
import com.sh1roko.sdjupocket.ui.component.SubPageScaffold
import com.sh1roko.sdjupocket.ui.component.TopBarAction
import com.sh1roko.sdjupocket.ui.component.rememberCampusClock
import com.sh1roko.sdjupocket.workspace.Workspace
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

private enum class PageChild { Manage, Exams }

/** Only the host chooses a destination. Restored routes never select new bytes with an old ID. */
@Composable
internal fun PluginPageScreen(
    id: String?,
    digest: String?,
    state: PluginState,
    workspace: Workspace,
    modules: ModuleSnapshot,
    active: Boolean,
    onBack: () -> Unit,
    onSaving: (Boolean) -> Unit,
    applyChange: suspend (PluginChange) -> Unit,
    overview: PluginOverview?,
) {
    val surface = LocalPlugins.current
    val page = surface.resolvePage(id, digest)
    val rows = remember(page, workspace.pageSettings) { page?.rows(workspace).orEmpty() }
    val owner = id?.substringBefore('/')
    val current = state.plugins.find { it.pkg.id == owner }
    val installed = current?.takeIf { it.pkg.sha256 == digest }
    var child by rememberSaveable(id, digest) { mutableStateOf<PageChild?>(null) }
    val canShowExams = page != null && modules.enabled(Builtin.Academic) &&
        rows.values.any { surface.opensExams(it, modules) }
    val shown = when (child) {
        PageChild.Exams -> PageChild.Exams.takeIf { canShowExams }
        PageChild.Manage -> PageChild.Manage.takeIf { installed != null }
        null -> null
    }
    LaunchedEffect(shown, child) { if (child != shown) child = null }
    var saving by remember { mutableStateOf(false) }
    val close = { if (!saving) child = null }
    AnimatedDetailPage(
        target = shown, isDetail = { it != null }, previousPage = { null }, retainBase = true,
        active = active && !saving, label = "plugin page", onBack = close,
    ) { target ->
        when (target) {
            null -> if (page == null) {
                // Never retain an outgoing plugin or a previous account's rendered data.
                SubPageScaffold("扩展页面", onBack) {
                    SettingsSection("页面暂不可用") {
                        when {
                            state.paused -> SettingsRow("全部扩展已暂停", subtitle = "在「更多 → 扩展管理」解除暂停后重试。")
                            owner in state.quarantined -> SettingsRow("扩展已隔离", subtitle = "请在「扩展管理」核对安装文件。")
                            current == null -> SettingsRow("扩展已移除", subtitle = "重新安装并启用扩展后，原来的快捷动作会恢复。")
                            installed == null -> SettingsRow(
                                "扩展版本已变化",
                                subtitle = "请在「更多 → 扩展管理」核对版本、权限和启用状态。若此版本仍有该页面，可从「更多」重新打开。",
                            )
                            else -> {
                                val reason = when {
                                    installed.blocked -> "扩展已隔离，请核对版本或来源。"
                                    !installed.ready -> "缺少所需权限，请核对授权后重新启用扩展。"
                                    !installed.enabled -> "此扩展已停用，重新启用后可以继续查看。"
                                    else -> "当前版本未提供此页面，请核对安装信息。"
                                }
                                SettingNavRow("管理当前扩展", subtitle = reason) {
                                    if (active && child == null && surface.current()) child = PageChild.Manage
                                }
                            }
                        }
                    }
                }
            } else key(page.spec.id, page.install.pkg.sha256) {
                PageCards(page, rows, modules, active && shown == null, onBack) { requested ->
                    if (active && child == null && surface.canOpen(page)) child = requested
                }
            }
            PageChild.Manage -> if (installed != null) {
                PluginScreen(
                    state, applyChange, active && shown == target, close,
                    onSaving = {
                        saving = it
                        onSaving(it)
                    },
                    onlyDigest = installed.pkg.sha256,
                    overview = overview,
                )
            }
            PageChild.Exams -> if (canShowExams) {
                CompositionLocalProvider(LocalViewModelStoreOwner provides moduleOwner(Builtin.Academic)) {
                    modules.detail(Destination.ExamsAndGrades)?.invoke(active && shown == target, close)
                }
            }
        }
    }
}

@Composable
private fun PageCards(
    page: PluginPageBinding,
    rows: Map<String, CardBinding>,
    modules: ModuleSnapshot,
    active: Boolean,
    onBack: () -> Unit,
    navigate: (PageChild) -> Unit,
) {
    val scroll = rememberLazyListState()
    val data = rememberPluginProjections(active, rows, modules, scroll)
    InkScaffold(
        title = if (LocalDensity.current.fontScale > 1.25f) "扩展" else "扩展页面", onBack = onBack,
        actions = {
            data.assignment?.let { reader ->
                if (reader.canRefresh || reader.refreshing) {
                    RefreshAction(reader.refreshing, enabled = active && reader.canRefresh, onClick = reader::refresh)
                }
            }
            TopBarAction("管理", enabled = active) { navigate(PageChild.Manage) }
        },
    ) { padding ->
        PluginPageList(page, rows, modules, padding, scroll, data) {
            if (it == Destination.ExamsAndGrades) navigate(PageChild.Exams)
        }
    }
}

/** Standalone and tab presentations share card keys, source attribution and permission checks. */
@Composable
internal fun PluginPageList(
    page: PluginPageBinding,
    rows: Map<String, CardBinding>,
    modules: ModuleSnapshot,
    padding: PaddingValues,
    scroll: LazyListState,
    data: PluginProjections,
    onOpen: (Destination) -> Unit,
) {
    val clock = rememberCampusClock(data.examVisible)
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        state = scroll,
        contentPadding = PaddingValues(
            start = 16.dp, end = 16.dp, top = padding.calculateTopPadding() + 12.dp,
            bottom = padding.calculateBottomPadding() + 24.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item("source") {
            Column(Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(page.title, style = MiuixTheme.textStyles.title2, modifier = Modifier.semantics { heading() })
                Text(
                    "${page.install.originLabel} · ${page.install.pkg.name} · ${page.install.pkg.version}",
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
        }
        items(page.cards, key = { it.card.id }) { card ->
            ExtensionSummary(
                rows.getValue(card.card.id), modules, clock, data,
                open = onOpen,
            )
        }
    }
}
