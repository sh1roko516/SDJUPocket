package com.sh1roko.sdjupocket.modules

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import com.sh1roko.sdjupocket.data.local.OverviewOptions
import com.sh1roko.sdjupocket.data.model.Semester
import com.sh1roko.sdjupocket.ui.screen.Destination
import java.time.Instant

/** One instance's presentation inputs. Navigation is restricted to its registered page. */
internal class SummaryInput(
    val inView: Boolean,
    val semester: Semester?,
    val clock: State<Instant>,
    val options: OverviewOptions,
    val open: (() -> Unit)?,
)

internal class SummaryRefresh(val loading: Boolean, val request: (stillAllowed: () -> Boolean) -> Unit)

/** Optional account data. Invoke the observer once per configured kind, not once per row. */
internal class SummarySource(
    val observe: @Composable () -> Unit,
    val manual: @Composable () -> SummaryRefresh,
)

/** Only functions and static metadata are retained by the catalog. */
internal class SummaryContent(
    val destination: Destination? = null,
    val source: SummarySource? = null,
    val usesClock: Boolean = false,
    val render: @Composable (SummaryInput) -> Unit,
)
