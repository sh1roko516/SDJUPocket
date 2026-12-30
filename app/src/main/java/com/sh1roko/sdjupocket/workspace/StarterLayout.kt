package com.sh1roko.sdjupocket.workspace

import com.sh1roko.sdjupocket.data.local.OverviewItem
import com.sh1roko.sdjupocket.data.local.OverviewLayout
import kotlinx.coroutines.flow.StateFlow

/** First-use choices change only the initial layout. They never enable a service or grant access. */
internal data class StarterLayout(val cards: Set<OverviewItem>, val tabs: Set<String>) {
    fun create(): WorkspaceState {
        val seed = WorkspaceState.migrate(OverviewLayout(hidden = OverviewItem.entries.toSet() - cards))
        val home = seed.active
        val pages = home.tabs.filter { it == Workspace.HOME || it == Workspace.MORE || it in tabs }
        return seed.copy(workspaces = listOf(home.copy(tabs = pages))).also { it.validate() }
    }
}

internal enum class StarterResult { Standard, Applied, Existing, MemoryOnly }

internal class WorkspaceOpening(val flow: StateFlow<WorkspaceState>, val result: StarterResult)
