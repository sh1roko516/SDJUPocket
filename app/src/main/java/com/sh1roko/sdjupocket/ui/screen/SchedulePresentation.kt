package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.sh1roko.sdjupocket.extensions.PluginCapability
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleSnapshot
import com.sh1roko.sdjupocket.ui.component.LoadingHint
import com.sh1roko.sdjupocket.ui.component.SettingChoiceRow
import com.sh1roko.sdjupocket.ui.component.SettingNavRow
import com.sh1roko.sdjupocket.ui.component.SettingsSection
import com.sh1roko.sdjupocket.ui.component.TopBarAction
import com.sh1roko.sdjupocket.workspace.PagePreference
import com.sh1roko.sdjupocket.workspace.Workspace
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** A tab may render a read-only week page. It cannot start unrelated account syncs on entry. */
internal class WeekPage(
    val binding: PluginPageBinding,
    val rows: Map<String, CardBinding>,
) {
    val preference get() = PagePreference(binding.spec.id, binding.install.settingsOrigin)
    fun matches(saved: PagePreference?) = saved != null && saved.page == binding.spec.id &&
        binding.install.settingsOrigin.accepts(saved.origin)
}

internal fun PluginSurface.weekPage(
    page: PluginPageBinding, plan: Workspace, modules: ModuleSnapshot,
): WeekPage? {
    if (!active(Builtin.ScheduleView, modules) || !canOpen(page)) return null
    val rows = page.rows(plan)
    if (rows.values.any { it.display.review || it.showsAssignment || it.showsExam || it.examSummary != null || it.showsCourse || it.linksExams }) return null
    if (rows.values.none { reads(it, modules, PluginCapability.Week) }) return null
    return WeekPage(page, rows)
}

internal fun PluginSurface.selectedWeek(plan: Workspace, modules: ModuleSnapshot): WeekPage? {
    val choice = plan.scheduleView ?: return null
    val page = pages[choice.page] ?: return null
    return weekPage(page, plan, modules)?.takeIf { it.matches(choice) }
}

@Composable
internal fun WeekViewChoice(plan: Workspace, modules: ModuleSnapshot, change: (Workspace) -> Unit) {
    val surface = LocalPlugins.current
    val options = remember(surface, modules, plan.pageSettings) {
        surface.pages.values.mapNotNull { surface.weekPage(it, plan, modules) }
    }
    val saved = plan.scheduleView
    if (saved == null && options.isEmpty()) return
    val selected = options.firstOrNull { it.matches(saved) }
    var editing by rememberSaveable(plan.id) { mutableStateOf(false) }
    val name = when {
        selected != null -> surface.pageLabel(selected.binding, compact = true)
        saved != null -> "扩展暂不可用，使用内置周课表"
        else -> "内置周课表"
    }
    SettingsSection("课表") {
        SettingNavRow("默认视图", subtitle = name) { editing = true }
    }
    if (editing) WorkspaceDialog("课表默认视图", { editing = false }) {
        WorkspaceHint("扩展只展示本周离线课程。查看指定日期、切换学期或编辑课程时使用内置周课表。")
        Column(Modifier.selectableGroup()) {
            SettingChoiceRow("内置周课表", saved == null, {
                change(plan.copy(scheduleView = null))
                editing = false
            }, subtitle = "按周浏览、查看教学日历和编辑规则")
            for (page in options) {
                val plugin = page.binding.install
                SettingChoiceRow(surface.pageLabel(page.binding, compact = true), page === selected, {
                    if (surface.weekPage(page.binding, plan, modules) != null) {
                        change(plan.copy(scheduleView = page.preference))
                        editing = false
                    }
                }, subtitle = "${plugin.originLabel} · ${plugin.pkg.name} · ${plugin.pkg.version}")
            }
        }
        if (saved != null && selected == null) {
            WorkspaceHint("原视图暂不可用，选择已保留。可在扩展管理中检查版本、权限和启用状态。")
        }
    }
}

/** One state drives the title actions and the tab body, including while the catalog is loading. */
internal class SchedulePresentation(
    val candidate: WeekPage?,
    val modules: ModuleSnapshot,
    val pending: Boolean,
    val builtIn: Boolean,
    val switch: (Boolean) -> Unit,
) {
    val visible = candidate?.takeUnless { builtIn }
    val waiting = pending && !builtIn
}

internal val LocalSchedulePresentation = compositionLocalOf<SchedulePresentation?> { null }

@Composable
internal fun ScheduleExtension(presentation: SchedulePresentation, padding: PaddingValues, active: Boolean) {
    val week = presentation.visible
    if (week == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { LoadingHint("正在读取课表视图") }
        return
    }
    val page = week.binding
    key(page.spec.id, page.install.pkg.sha256) {
        val scroll = rememberLazyListState()
        val data = rememberPluginProjections(active, week.rows, presentation.modules, scroll)
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Box(Modifier.widthIn(max = 720.dp).fillMaxSize()) {
                PluginPageList(page, week.rows, presentation.modules, padding, scroll, data, onOpen = {})
            }
        }
    }
}

@Composable
internal fun ScheduleViewNotice() {
    val presentation = LocalSchedulePresentation.current ?: return
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        val available = presentation.candidate != null
        Text(
            when {
                available -> "正在使用内置周课表"
                presentation.pending -> "正在检查扩展"
                else -> "扩展暂不可用，已显示内置周课表"
            },
            modifier = Modifier.weight(1f),
            style = MiuixTheme.textStyles.footnote2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        if (available) TopBarAction("返回扩展") { presentation.switch(false) }
    }
}
