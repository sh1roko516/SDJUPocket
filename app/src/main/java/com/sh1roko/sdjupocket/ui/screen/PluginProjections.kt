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
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.sh1roko.sdjupocket.contracts.academic.ExamGroup
import com.sh1roko.sdjupocket.data.local.CampusDataChanges
import com.sh1roko.sdjupocket.data.local.OverviewItem
import com.sh1roko.sdjupocket.data.model.campusTimeZone
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleSnapshot
import com.sh1roko.sdjupocket.ui.viewmodel.AcademicState
import com.sh1roko.sdjupocket.ui.viewmodel.AcademicViewModel
import com.sh1roko.sdjupocket.ui.viewmodel.StudyViewModel
import java.time.Instant
import java.time.LocalDateTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.withContext

internal class PluginProjections(
    val course: State<String?>?,
    val exams: StateFlow<AcademicState<List<ExamGroup>>>?,
    val examVisible: Boolean,
    val assignment: AssignmentReader?,
)

/** Both surfaces key rows by their actual lazy-list keys, including duplicate overview instances. */
@Composable
internal fun rememberPluginProjections(
    active: Boolean,
    rows: Map<String, CardBinding>,
    modules: ModuleSnapshot,
    scroll: LazyListState,
    builtins: List<OverviewItem> = emptyList(),
): PluginProjections {
    val surface = LocalPlugins.current
    val courses = remember(surface, rows, modules) { rows.filterValues { surface.readsCourse(it, modules) } }
    val exams = remember(surface, rows, modules) { rows.filterValues { surface.readsExams(it, modules) } }
    val course = rememberVisibleCourse(active, courses, modules, scroll)
    val assignments = remember(surface, rows, modules) { rows.filterValues { surface.readsAssignments(it, modules) } }
    val reader = rememberVisibleAssignments(active, OverviewItem.Homework !in builtins, assignments, modules, scroll)
    val column = if (exams.isEmpty()) null else viewModel<AcademicViewModel>(moduleOwner(Builtin.Academic)).exams
    val visible by remember(scroll, surface, exams) {
        derivedStateOf { scroll.layoutInfo.visibleItemsInfo.firstNotNullOfOrNull { exams[it.key] } }
    }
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
    return remember(course, column, inView, reader) { PluginProjections(course, column?.state, inView, reader) }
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
): AssignmentReader? {
    if (candidates.isEmpty()) return null
    val surface = LocalPlugins.current
    val visible by remember(scroll, candidates) {
        derivedStateOf { scroll.layoutInfo.visibleItemsInfo.firstNotNullOfOrNull { candidates[it.key] } }
    }
    val owner = visible ?: return null
    val study = viewModel<StudyViewModel>(moduleOwner(Builtin.Study))
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val epoch = study.bindingRevisions.collectAsState().value
    return key(study, epoch) {
        // Only retain a display snapshot during transitions. A hidden tab does not
        // observe the full study state. A relink immediately drops this snapshot.
        val frame = remember { mutableStateOf<AssignmentFrame?>(null) }
        val current by rememberUpdatedState(newValue = {
            study.ownsBinding(epoch) && surface.readsAssignments(owner, modules)
        })
        val foreground by rememberUpdatedState(active)
        // A refresh can finish between catalog publication and recomposition. Restart
        // on each new surface to replay any final state rejected by the old guard.
        if (active) LaunchedEffect(surface, lifecycle, automatic, modules.activation(Builtin.Study)) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                // Account changes in another window can leave equal UI values. Recheck
                // when the model acknowledges the new binding as well as on UI updates.
                study.state.combine(study.linkChanges) { ui, _ -> ui }.collectLatest { ui ->
                    if (!current() || study.state.value !== ui) return@collectLatest
                    if (automatic && ui.needsAssignments()) study.loadIfNeeded()
                    while (current() && study.state.value === ui) {
                        val next = ui.assignmentFrame(Instant.now())
                        frame.value = next
                        delay(next.nextTickMillis ?: break)
                    }
                }
            }
        }
        remember {
            AssignmentReader(
                frame = { if (current()) frame.value else null },
                refreshNow = { if (foreground && current()) study.refresh() },
            )
        }
    }
}

/** Do not start the timetable UI or sync. Share one local read while any approved card is visible. */
@Composable
private fun rememberVisibleCourse(
    active: Boolean,
    candidates: Map<String, CardBinding>,
    modules: ModuleSnapshot,
    scroll: LazyListState,
): State<String?>? {
    if (candidates.isEmpty()) return null
    val surface = LocalPlugins.current
    val visible by remember(scroll, surface, candidates) {
        derivedStateOf {
            scroll.layoutInfo.visibleItemsInfo.firstNotNullOfOrNull { candidates[it.key] }
        }
    }
    val binding = visible ?: return null
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // Scrolling between visible cards changes who authorizes the next read, not the shared
    // projection. Losing the last visible card, account, grant or activation drops both.
    return key(surface, modules) {
        val reader by rememberUpdatedState(binding)
        val foreground by rememberUpdatedState(active)
        produceState<String?>(null, lifecycle) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                try {
                    // Retain already visible text through a child transition. Stop reads
                    // while covered, and clear on pause, revocation or loss of the last card.
                    snapshotFlow { foreground }.collectLatest { shown ->
                        if (!shown) return@collectLatest
                        CampusDataChanges.events.onSubscription { emit(Unit) }.collectLatest {
                            while (true) {
                                val owner = reader
                                if (!surface.readsCourse(owner, modules)) break
                                val text = try {
                                    withContext(Dispatchers.IO) {
                                        surface.courseText(owner, modules, LocalDateTime.now(campusTimeZone))
                                    }
                                } catch (cancel: CancellationException) {
                                    throw cancel
                                } catch (_: Exception) {
                                    "暂时无法读取离线课表"
                                }
                                value = text.takeIf { surface.readsCourse(reader, modules) }
                                delay(60_000L - System.currentTimeMillis() % 60_000L)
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
