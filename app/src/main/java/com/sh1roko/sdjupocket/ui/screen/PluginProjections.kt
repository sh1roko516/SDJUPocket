package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.sh1roko.sdjupocket.data.local.CampusDataChanges
import com.sh1roko.sdjupocket.data.model.campusTimeZone
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleSnapshot
import com.sh1roko.sdjupocket.ui.viewmodel.AcademicViewModel
import java.time.LocalDateTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.withContext

internal class PluginProjections(
    val course: State<String?>?,
    val academic: AcademicViewModel?,
    val examVisible: Boolean,
)

/** Both surfaces key rows by their actual lazy-list keys, including duplicate overview instances. */
@Composable
internal fun rememberPluginProjections(
    active: Boolean,
    rows: Map<String, CardBinding>,
    modules: ModuleSnapshot,
    scroll: LazyListState,
    sharedAcademic: AcademicViewModel? = null,
    automaticExams: Boolean = true,
): PluginProjections {
    val surface = LocalPlugins.current
    val courses = remember(surface, rows, modules) { rows.filterValues { surface.readsCourse(it, modules) } }
    val exams = remember(surface, rows, modules) { rows.filterValues { surface.readsExams(it, modules) } }
    val course = rememberVisibleCourse(active, courses, modules, scroll)
    val academic = if (exams.isEmpty()) null else sharedAcademic ?: viewModel<AcademicViewModel>(moduleOwner(Builtin.Academic))
    val visible by remember(scroll, surface, exams) {
        derivedStateOf { scroll.layoutInfo.visibleItemsInfo.firstNotNullOfOrNull { exams[it.key] } }
    }
    if (automaticExams && academic != null) {
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        // A changed catalog must recheck the grant without automatically retrying a failed
        // login. Only resume or a new academic session restarts this visibility gate.
        val allowed by rememberUpdatedState(newValue = {
            active && visible?.let { surface.readsExams(it, modules) } == true
        })
        LaunchedEffect(academic, modules.activation(Builtin.Academic), lifecycle) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                snapshotFlow { allowed() }.first { it }
                if (allowed() && academic.exams.value.needsRefresh()) academic.loadExams()
            }
        }
    }
    val inView = active && academic != null && visible != null
    return remember(course, academic, inView) { PluginProjections(course, academic, inView) }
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
