package com.sh1roko.sdjupocket.modules

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import com.sh1roko.sdjupocket.data.local.OverviewItem
import com.sh1roko.sdjupocket.data.local.OverviewOptions
import com.sh1roko.sdjupocket.extensions.PluginNode
import com.sh1roko.sdjupocket.ui.screen.Destination
import com.sh1roko.sdjupocket.workspace.WorkspaceCard
import java.time.Instant

/** One instance's presentation inputs. Navigation is restricted to its registered page. */
internal class SummaryInput(
    val inView: Boolean,
    val courses: CourseSummaries?,
    val offset: Int,
    val clock: State<Instant>,
    val options: OverviewOptions,
    val open: (() -> Unit)?,
    val presentation: PluginNode? = null,
)

internal class SummaryRefresh(val loading: Boolean, val request: (stillAllowed: () -> Boolean) -> Unit)

internal typealias SummaryRenderer = @Composable (SummaryInput) -> Unit

/** Only functions and static metadata are retained by the catalog. */
internal class SummaryContent(
    val destination: Destination? = null,
    val tab: String? = null,
    // A first-party summary and a plugin projection may share the same refresh.
    val manual: (@Composable (native: Boolean) -> SummaryRefresh)? = null,
    val usesClock: Boolean = false,
    val source: ((OverviewOptions, ModuleSnapshot) -> OverviewItem?)? = null,
    val bind: @Composable (active: Boolean) -> SummaryRenderer,
)

/** Visible cards can use another card's reader, or opt out when showing local decoration only. */
internal fun ModuleSnapshot.summarySource(card: WorkspaceCard): OverviewItem? {
    val item = card.item ?: return null
    val source = summary(item)?.source ?: return item
    return source(card.options, this)
}
