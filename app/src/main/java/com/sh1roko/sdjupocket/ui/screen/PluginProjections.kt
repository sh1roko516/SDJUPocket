package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sh1roko.sdjupocket.contracts.academic.ExamGroup
import com.sh1roko.sdjupocket.data.local.CampusDataChanges
import com.sh1roko.sdjupocket.data.local.OverviewItem
import com.sh1roko.sdjupocket.extensions.PluginCapability
import com.sh1roko.sdjupocket.extensions.WeekDisplay
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleSnapshot
import com.sh1roko.sdjupocket.modules.studyModel
import com.sh1roko.sdjupocket.platform.api.ReadSnapshot
import com.sh1roko.sdjupocket.ui.viewmodel.AcademicState
import com.sh1roko.sdjupocket.ui.viewmodel.AcademicViewModel
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext

internal class PluginProjections(
    val course: State<ReadSnapshot<PluginCapability, String>?>?,
    val week: State<ReadSnapshot<PluginCapability, WeekDisplay>?>?,
    val exams: StateFlow<AcademicState<List<ExamGroup>>>?,
    val examVisible: Boolean,
    val assignment: AssignmentReader?,
)

// Candidate maps have already been filtered by capability and instance permissions.
// Page surfaces still have one binding per row. The overview may have two.
@Composable
private fun rememberVisibleBinding(
    scroll: LazyListState,
    candidates: Map<String, CardBinding>,
    viewport: OverviewViewport?,
) = remember(scroll, candidates, viewport) {
    derivedStateOf {
        val layout = scroll.layoutInfo
        layout.visibleItemsInfo.firstNotNullOfOrNull { item ->
            if (viewport == null) candidates[item.key]
            else viewport.reader(item.key, candidates, item.offset, layout.viewportStartOffset, layout.viewportEndOffset)
        }
    }
}

@Composable
internal fun rememberPluginProjections(
    active: Boolean,
    rows: Map<String, CardBinding>,
    modules: ModuleSnapshot,
    scroll: LazyListState,
    builtins: List<OverviewItem> = emptyList(),
    viewport: OverviewViewport? = null,
): PluginProjections {
    val surface = LocalPlugins.current
    val courses = remember(surface, rows, modules) { rows.filterValues { surface.readsCourse(it, modules) } }
    val exams = remember(surface, rows, modules) { rows.filterValues { surface.readsExams(it, modules) } }
    val weeks = remember(surface, rows, modules) { rows.filterValues { surface.reads(it, modules, PluginCapability.Week) } }
    val course = rememberVisibleRead(active, courses, modules, scroll, viewport, PluginCapability.Course,
        onFailure = { "暂时无法读取离线课表" },
        nextTick = { it.truncatedTo(java.time.temporal.ChronoUnit.MINUTES).plusSeconds(60) },
    ) { owner, time -> surface.courseText(owner, modules, time) }
    val week = rememberVisibleRead(active, weeks, modules, scroll, viewport, PluginCapability.Week,
        onFailure = { WeekDisplay(it.toLocalDate(), notice = "暂时无法读取本周课表，请重新打开") },
        nextTick = { it.atZone(surface.zone).toLocalDate().plusDays(1).atStartOfDay(surface.zone).toInstant() },
    ) { owner, time -> surface.weekDisplay(owner, modules, time.toLocalDate()) }
    val assignments = remember(surface, rows, modules) { rows.filterValues { surface.readsAssignments(it, modules) } }
    val reader = rememberVisibleAssignments(active, OverviewItem.Homework !in builtins, assignments, modules, scroll, viewport)
    val column = if (exams.isEmpty()) null else viewModel<AcademicViewModel>(moduleOwner(Builtin.Academic)).exams
    val visible by rememberVisibleBinding(scroll, exams, viewport)
    if (OverviewItem.Exams !in builtins && column != null) {
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        // A changed catalog must recheck the grant without automatically retrying a failed
        // login. Only resume or a new academic session restarts this visibility gate.
        val allowed by rememberUpdatedState(newValue = {
            active && visible?.let { surface.readsExams(it, modules) } == true
        })
        LaunchedEffect(column, lifecycle) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                var firstVisible = true
                // Authorization can change between a catalog write and recomposition.
                // Restart the visibility check only on denial, never on unrelated updates.
                column.recheck.collectLatest {
                    snapshotFlow { allowed() }.collectLatest { shown ->
                        if (shown && allowed()) {
                            val automatic = firstVisible
                            firstVisible = false
                            column.observe(automatic) { allowed() }
                        }
                    }
                }
            }
        }
    }
    val inView = active && column != null && visible != null
    return remember(course, week, column, inView, reader) {
        PluginProjections(course, week, column?.state, inView, reader)
    }
}

internal class AssignmentReader(
    private val frame: () -> AssignmentFrame?,
    private val refreshNow: () -> Unit,
) {
    fun display() = frame()?.display
    val refreshing get() = frame()?.refreshing == true
    val canRefresh get() = frame()?.canRefresh == true
    fun refresh() { if (canRefresh) refreshNow() }
}

/** One shared study model for the tab, overview and plugin pages. Never load on prefetch. */
@Composable
private fun rememberVisibleAssignments(
    active: Boolean,
    automatic: Boolean,
    candidates: Map<String, CardBinding>,
    modules: ModuleSnapshot,
    scroll: LazyListState,
    viewport: OverviewViewport?,
): AssignmentReader? {
    if (candidates.isEmpty()) return null
    val surface = LocalPlugins.current
    val visible by rememberVisibleBinding(scroll, candidates, viewport)
    val owner = visible ?: return null
    val study = studyModel()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val epoch = study.bindingRevisions.collectAsState().value
    return key(study, epoch, surface, modules.activation(Builtin.Study)) {
        // Only retain a display snapshot during transitions. A hidden tab does not
        // observe the full study state. A relink immediately drops this snapshot.
        val frame = remember { mutableStateOf<ReadSnapshot<PluginCapability, AssignmentFrame>?>(null) }
        val permit by rememberUpdatedState(remember(surface, owner, modules) {
            surface.access(owner, modules, PluginCapability.Assignments).restrictedTo { study.ownsBinding(epoch) }
        })
        val current = remember { { permit.current() } }
        val foreground by rememberUpdatedState(active)
        // A refresh can finish between catalog publication and recomposition. Restart
        // on each new surface to replay any final state rejected by the old guard.
        if (active) LaunchedEffect(surface, lifecycle, automatic, modules.activation(Builtin.Study)) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                // A ViewModel sync can outlive the last visible card. Limit only this auto-reader
                // to its RESUMED job. Other consumers can still join and keep the same sync alive.
                val visibleJob = coroutineContext.job
                val autoRead = { visibleJob.isActive && foreground && current() }
                // Each frame identifies the revision it belongs to, even across two empty accounts.
                study.state.collectLatest { ui ->
                    if (ui.bindingRevision != epoch || !current() || study.state.value !== ui) return@collectLatest
                    if (automatic && ui.needsAssignments()) study.loadIfNeeded(autoRead)
                    while (current() && study.state.value === ui) {
                        val next = ui.assignmentFrame(Instant.now())
                        frame.value = permit.capture(next)
                        delay(next.nextTickMillis ?: break)
                    }
                }
            }
        }
        remember {
            AssignmentReader(
                frame = { if (current()) frame.value?.valueFor(PluginCapability.Assignments) else null },
                refreshNow = { if (foreground && current()) study.refreshIf(current) },
            )
        }
    }
}

/** Share one local projection per capability and visible surface. No reads for lazy-list prefetch. */
@Composable
private fun <T : Any> rememberVisibleRead(
    active: Boolean,
    candidates: Map<String, CardBinding>,
    modules: ModuleSnapshot,
    scroll: LazyListState,
    viewport: OverviewViewport?,
    capability: PluginCapability,
    onFailure: (LocalDateTime) -> T,
    nextTick: (Instant) -> Instant,
    load: suspend (CardBinding, LocalDateTime) -> T?,
): State<ReadSnapshot<PluginCapability, T>?>? {
    if (candidates.isEmpty()) return null
    val surface = LocalPlugins.current
    val visible by rememberVisibleBinding(scroll, candidates, viewport)
    val binding = visible ?: return null
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    return key(surface, modules, capability) {
        val reader by rememberUpdatedState(binding)
        val foreground by rememberUpdatedState(active)
        produceState<ReadSnapshot<PluginCapability, T>?>(null, lifecycle) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                try {
                    snapshotFlow { foreground }.collectLatest { shown ->
                        if (!shown) return@collectLatest
                        CampusDataChanges.events.onSubscription { emit(Unit) }.collectLatest {
                            // Invalidate the old value before switching dispatchers, including on restore.
                            value = null
                            while (true) {
                                val revision = CampusDataChanges.revision
                                val owner = reader
                                val access = surface.access(owner, modules, capability)
                                if (!access.current()) break
                                val at = Instant.now()
                                val until = nextTick(at)
                                val grant = access.restrictedTo {
                                    CampusDataChanges.revision == revision && nextTick(Instant.now()) == until
                                }
                                val time = at.atZone(surface.zone).toLocalDateTime()
                                val result = try {
                                    withContext(Dispatchers.IO) { grant.read { load(owner, time) } }
                                } catch (cancel: CancellationException) {
                                    throw cancel
                                } catch (_: Exception) {
                                    grant.capture(onFailure(time))
                                }
                                if (!surface.reads(reader, modules, capability)) break
                                value = result
                                // Check wall-clock changes without reloading a whole week every minute.
                                while (true) {
                                    val now = Instant.now()
                                    if (nextTick(now) != until) break
                                    delay(Duration.between(now, until).toMillis().coerceIn(1L, 60_000L))
                                }
                                value = null
                            }
                            value = null
                        }
                    }
                } finally {
                    value = null
                }
            }
        }
    }
}
