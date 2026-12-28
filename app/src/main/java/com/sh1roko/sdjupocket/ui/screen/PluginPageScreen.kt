package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sh1roko.sdjupocket.extensions.PluginChange
import com.sh1roko.sdjupocket.extensions.PluginState
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleSnapshot
import com.sh1roko.sdjupocket.ui.component.AnimatedDetailPage
import com.sh1roko.sdjupocket.ui.component.InkScaffold
import com.sh1roko.sdjupocket.ui.component.SettingsRow
import com.sh1roko.sdjupocket.ui.component.SettingsSection
import com.sh1roko.sdjupocket.ui.component.SubPageScaffold
import com.sh1roko.sdjupocket.ui.component.TopBarAction
import com.sh1roko.sdjupocket.ui.component.rememberCampusClock
import com.sh1roko.sdjupocket.ui.viewmodel.AcademicViewModel
import kotlinx.coroutines.flow.first
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

private enum class PageChild { Manage, Exams }

/** Only the host chooses a destination. Restored routes never select new bytes with an old ID. */
@Composable
internal fun PluginPageScreen(
    id: String?,
    digest: String?,
    state: PluginState,
    modules: ModuleSnapshot,
    active: Boolean,
    onBack: () -> Unit,
    onSaving: (Boolean) -> Unit,
    applyChange: suspend (PluginChange) -> Unit,
) {
    val surface = LocalPlugins.current
    val page = surface.resolvePage(id, digest)
    val installed = state.plugins.find { it.pkg.id == id?.substringBefore('/') && it.pkg.sha256 == digest }
    var child by rememberSaveable(id, digest) { mutableStateOf<PageChild?>(null) }
    val canShowExams = page != null && modules.enabled(Builtin.Academic) &&
        page.cards.any { surface.opensExams(it, modules) }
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
                SubPageScaffold("插件页面", onBack) {
                    SettingsSection("页面暂不可用") {
                        SettingsRow("请返回「更多」查看可用插件", subtitle = "插件可能已更新、移除、停用或被撤销权限。")
                    }
                }
            } else key(page.spec.id, page.install.pkg.sha256) {
                PageCards(page, modules, active && shown == null, onBack) { requested ->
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
                    onlyPluginId = installed.pkg.id,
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
    modules: ModuleSnapshot,
    active: Boolean,
    onBack: () -> Unit,
    navigate: (PageChild) -> Unit,
) {
    val surface = LocalPlugins.current
    val scroll = rememberLazyListState()
    val courses = remember(page, modules, surface) {
        page.cards.filter { surface.readsCourse(it, modules) }.associateBy { it.card.id }
    }
    val exams = remember(page, modules, surface) {
        page.cards.filter { surface.readsExams(it, modules) }.associateBy { it.card.id }
    }
    val course = rememberVisibleCourse(active, courses, modules, scroll)
    val academic = if (exams.isEmpty()) null else viewModel<AcademicViewModel>(moduleOwner(Builtin.Academic))
    val examVisible by remember(exams, scroll) {
        derivedStateOf { exams.isNotEmpty() && scroll.layoutInfo.visibleItemsInfo.any { it.key in exams } }
    }
    if (academic != null) {
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        val foreground by rememberUpdatedState(active)
        // One opportunity per resume. Scrolling back to the same card or closing a
        // child page should not loop the campus login after an offline failure.
        LaunchedEffect(academic, page, modules.activation(Builtin.Academic), surface, lifecycle) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                snapshotFlow { foreground && examVisible }.first { it }
                if (surface.canOpen(page) && exams.values.any { surface.readsExams(it, modules) } &&
                    academic.exams.value.needsRefresh()) academic.loadExams()
            }
        }
    }
    val clock = rememberCampusClock(active && examVisible)
    InkScaffold(
        title = "插件页面", onBack = onBack,
        actions = { TopBarAction("管理", enabled = active) { navigate(PageChild.Manage) } },
    ) { padding ->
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
                        "本地插件 · ${page.install.pkg.name} · ${page.install.pkg.version}",
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
            }
            items(page.cards, key = { it.card.id }) { card ->
                ExtensionSummary(
                    card, modules, clock, course, academic, showManage = false,
                    open = { if (it == Destination.ExamsAndGrades) navigate(PageChild.Exams) },
                )
            }
        }
    }
}
