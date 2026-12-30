package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.sh1roko.sdjupocket.modules.ModuleSnapshot
import com.sh1roko.sdjupocket.ui.component.FeatureIcon
import com.sh1roko.sdjupocket.ui.component.SettingNavRow
import com.sh1roko.sdjupocket.ui.component.SettingsRowDivider
import com.sh1roko.sdjupocket.ui.theme.TabFolderIcon
import com.sh1roko.sdjupocket.workspace.NavShortcut
import com.sh1roko.sdjupocket.workspace.Workspace
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Link

/** Only a page participates in tab transitions, selection and back history. */
internal sealed interface BarEntry {
    val id: String
    data class Page(override val id: String, val tab: MainTab) : BarEntry
    data class Action(override val id: String, val target: BarTarget) : BarEntry
    data class Folder(override val id: String, val name: String, val targets: List<BarTarget>) : BarEntry
}

/** Never turn an arbitrary destination, URL or saved label into an action. */
internal sealed interface BarTarget {
    val id: String
    val title: String
    data class Native(override val id: String, override val title: String, val destination: Destination) : BarTarget
    data class Extension(val page: PluginPageBinding, override val title: String) : BarTarget {
        override val id get() = page.spec.id
    }
}

private fun PluginSurface.shortcut(id: String, modules: ModuleSnapshot): BarTarget? {
    if (id == NavShortcut.PAYMENT) {
        return if (modules.allowsTab(id) && modules.allows(Destination.QuickPayment)) {
            BarTarget.Native(id, workspaceLabel(id), Destination.QuickPayment)
        } else null
    }
    val action = modules.actions.singleOrNull { it.id == id }
    if (action != null) {
        return modules.resolveAction(id)?.let { BarTarget.Native(id, action.title, it) }
    }
    val page = pages[id]?.takeIf(::canOpen) ?: return null
    return BarTarget.Extension(page, pageLabel(page, compact = true))
}

internal fun PluginSurface.canLaunchShortcut(id: String, modules: ModuleSnapshot): Boolean =
    shortcut(id, modules) != null

internal fun PluginSurface.barEntries(
    workspace: Workspace, modules: ModuleSnapshot, tabs: List<MainTab>,
): List<BarEntry> = buildList {
    for (id in workspace.tabs) {
        val entry = workspace.navigation[id]
        if (entry == null) {
            val tab = modules.resolveTab(id)?.let(MainTab::valueOf) ?: continue
            if (tab in tabs) add(BarEntry.Page(id, tab))
            continue
        }
        val targets = entry.targets.mapNotNull { shortcut(it, modules) }
        if (targets.isEmpty()) continue
        // One remaining action must still require a second tap inside a folder.
        val name = entry.folder
        if (name == null) add(BarEntry.Action(id, targets.single()))
        else add(BarEntry.Folder(id, name, targets))
    }
    // A widget or dated shortcut can temporarily open a hidden tab. Keep the selected
    // page and the other permanent pages accessible even when all five slots are used.
    val extra = tabs.lastOrNull() ?: return@buildList
    val extraId = modules.tabId(extra.name) ?: return@buildList
    if (extraId in workspace.tabs || !modules.allowsTab(extraId)) return@buildList
    if (size == Workspace.MAX_TABS) removeAt(indexOfLast { it !is BarEntry.Page })
    add(BarEntry.Page(extraId, extra))
}

internal fun BarTarget.icon(modules: ModuleSnapshot): ImageVector = when (this) {
    is BarTarget.Extension -> MiuixIcons.Link
    is BarTarget.Native -> modules.more.values.asSequence().flatten()
        .firstOrNull { it.destination == destination }?.icon?.invoke() ?: modules.owner(destination).icon()
}

internal fun BarEntry.icon(modules: ModuleSnapshot): ImageVector = when (this) {
    is BarEntry.Page -> tab.icon
    is BarEntry.Action -> target.icon(modules)
    is BarEntry.Folder -> TabFolderIcon
}

@Composable
internal fun BarEntry.title(): String = when (this) {
    is BarEntry.Page -> stringResource(tab.labelRes)
    is BarEntry.Action -> target.title
    is BarEntry.Folder -> name
}

@Composable
internal fun NavigationFolder(
    folder: BarEntry.Folder,
    modules: ModuleSnapshot,
    dismiss: () -> Unit,
    launch: (BarTarget) -> Unit,
) {
    WorkspaceDialog(folder.name, dismiss) {
        folder.targets.forEachIndexed { index, target ->
            key(target.id) {
                if (index > 0) SettingsRowDivider(startInset = 64.dp)
                val subtitle = when (target) {
                    is BarTarget.Extension -> "扩展 · ${target.page.install.pkg.name}"
                    is BarTarget.Native -> if (target.destination == Destination.QuickPayment) "出示后返回当前页面" else null
                }
                SettingNavRow(target.title, subtitle = subtitle, leading = { FeatureIcon(target.icon(modules)) }) {
                    dismiss()
                    launch(target)
                }
            }
        }
    }
}
