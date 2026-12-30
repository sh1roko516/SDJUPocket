package com.sh1roko.sdjupocket.modules

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.sh1roko.sdjupocket.data.local.OverviewItem
import com.sh1roko.sdjupocket.data.local.OverviewOption
import com.sh1roko.sdjupocket.data.model.SchoolCalendar
import com.sh1roko.sdjupocket.di.ServiceLocator
import com.sh1roko.sdjupocket.features.schedule.ScheduleDays
import com.sh1roko.sdjupocket.school.SchoolSources
import com.sh1roko.sdjupocket.ui.component.RefreshAction
import com.sh1roko.sdjupocket.ui.component.TopBarAction
import com.sh1roko.sdjupocket.ui.screen.ClockSummary
import com.sh1roko.sdjupocket.ui.screen.Destination
import com.sh1roko.sdjupocket.ui.screen.LocalSchedulePresentation
import com.sh1roko.sdjupocket.ui.screen.ScheduleExtension
import com.sh1roko.sdjupocket.ui.screen.ScheduleScreen
import com.sh1roko.sdjupocket.ui.screen.TodayScheduleCard
import com.sh1roko.sdjupocket.ui.screen.moduleOwner
import com.sh1roko.sdjupocket.ui.viewmodel.CourseDays
import com.sh1roko.sdjupocket.ui.viewmodel.ScheduleOverviewViewModel
import com.sh1roko.sdjupocket.ui.viewmodel.ScheduleViewModel
import com.sh1roko.sdjupocket.workspace.WorkspaceCard
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** Compose restores saved values before it compares inputs. A destroyed window can miss a
 * whole A → B → A cycle. Only compare the visit sequence within the process that issued it. */
internal class SchoolWindowKey(
    visit: SchoolSources.Visit<*>,
    private val process: String = processId,
) {
    private val school = visit.source.id.value
    private val sequence = visit.sequence

    fun save(key: String) = "$school/$process/$sequence/$key"

    fun restore(saved: String): String? {
        val parts = saved.split('/', limit = 4)
        if (parts.size != 4 || parts[0] != school || parts[1].isEmpty()) return null
        val previous = parts[2].toLongOrNull() ?: return null
        if (parts[1] == process && previous != sequence) return null
        return parts[3].takeIf { it.isNotEmpty() }
    }

    private companion object {
        val processId = UUID.randomUUID().toString()
    }
}

@Composable
internal fun rememberSchoolKey(visit: SchoolSources.Visit<*>): String {
    val saver = remember(visit) {
        val keys = SchoolWindowKey(visit)
        Saver<String, String>(save = { keys.save(it) }, restore = keys::restore)
    }
    return rememberSaveable(visit, saver = saver) { UUID.randomUUID().toString() }
}

private fun windowTermSaver(calendar: SchoolCalendar) = Saver<ScheduleViewModel.WindowTerm, String>(
    save = { it.selected?.key },
    restore = { ScheduleViewModel.WindowTerm(calendar.parseKey(it)) },
)

/** Restore the editor's term before the first composition, without opening an unused week page. */
@Composable
internal fun rememberScheduleFactory(activation: Any?, revision: Int): ViewModelProvider.Factory {
    val calendar = ServiceLocator.schoolCalendar
    val saver = remember(calendar) { windowTermSaver(calendar) }
    val term = rememberSaveable(activation, revision, calendar, saver = saver) { ScheduleViewModel.WindowTerm() }
    return remember(term) {
        viewModelFactory {
            initializer { ScheduleViewModel(ServiceLocator.schedule, term) }
        }
    }
}

internal data class CourseDemand(val offsets: Set<Int>, val clockWeek: Boolean) {
    companion object {
        fun from(cards: List<WorkspaceCard>): CourseDemand? {
            val offsets = cards.mapNotNullTo(mutableSetOf()) { card ->
                if (card.item == OverviewItem.Schedule && card.visible) card.offset else null
            }
            val week = cards.any { it.visible && it.item == OverviewItem.Clock && it.options[OverviewOption.Week] }
            return if (offsets.isEmpty() && !week) null else CourseDemand(offsets, week)
        }
    }
}

internal class CourseSummaries(
    val today: LocalDate,
    private val model: ScheduleOverviewViewModel,
    val open: (LocalDate) -> Unit,
) {
    val zone get() = model.calendar.zone

    @Composable
    fun visible(): CourseDays? = model.visible(model.state.collectAsState().value, today)
}

/** One subscription outside the lazy list. Style, order and unrelated modules cannot restart it. */
@Composable
internal fun rememberCourseSummaries(
    active: Boolean,
    modules: ModuleSnapshot,
    cards: List<WorkspaceCard>,
    clock: State<Instant>,
    open: (LocalDate) -> Unit,
): CourseSummaries? {
    if (!modules.enabled(Builtin.ScheduleData)) return null
    val demand = remember(cards) { CourseDemand.from(cards) } ?: return null
    val model = viewModel<ScheduleOverviewViewModel>(moduleOwner(Builtin.ScheduleData))
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val calendar = model.calendar
    val today by remember(clock, calendar) { derivedStateOf { clock.value.atZone(calendar.zone).toLocalDate() } }
    if (active) LaunchedEffect(lifecycle, model, demand, today, calendar) {
        val dates = ScheduleDays(today, demand.offsets, demand.clockWeek, calendar)
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { model.observe(dates) }
    }
    return CourseSummaries(today, model, open)
}

internal fun daySummary() = SummaryContent(
    usesClock = true,
    manual = {
        val feed = viewModel<ScheduleOverviewViewModel>(moduleOwner(Builtin.ScheduleData))
        SummaryRefresh(feed.refreshing.collectAsState().value, feed::refreshIf)
    },
) { _ ->
    val render: SummaryRenderer = { input ->
        val feed = input.courses
        if (feed != null) {
            val date = feed.today.plusDays(input.offset.toLong())
            val day = feed.visible()?.days?.get(date)
            TodayScheduleCard(day, input.clock, input.options, { feed.open(date) }, input.offset == 1, feed.zone)
        }
    }
    render
}

internal fun clockSummary() = SummaryContent(
    usesClock = true,
    // The clock owns no request. Joining the course reader retries the local week without
    // inventing a course date for ScheduleDays.schoolTerms or refreshing the school twice.
    source = { options, modules ->
        OverviewItem.Schedule.takeIf { options[OverviewOption.Week] && modules.enabled(Builtin.ScheduleData) }
    },
) { _ ->
    val render: SummaryRenderer = { input ->
        val feed = input.courses?.takeIf { input.options[OverviewOption.Week] }
        ClockSummary(input.inView, feed?.visible()?.calendar, input.options, feed?.zone ?: ServiceLocator.schoolCalendar.zone)
    }
    render
}

internal fun scheduleTab() = TabContent(
    actions = actions@{ open ->
        val display = LocalSchedulePresentation.current
        if (display != null && (display.visible != null || display.waiting)) {
            TopBarAction("周课表") { display.switch(true) }
            return@actions
        }
        val schedule: ScheduleViewModel = viewModel(moduleOwner(Builtin.ScheduleView))
        val state by schedule.uiState.collectAsState()
        // A blocked source already offers a recovery action beside its explanation.
        if (!state.needsSource) {
            if (state.loaded && !state.includesSchool) {
                TopBarAction("来源", enabled = !state.locating && !state.refreshing) { open(Destination.ScheduleSources) }
            } else {
                RefreshAction(refreshing = state.loading || state.refreshing, enabled = !state.locating) { schedule.load(true) }
            }
            TopBarAction("规则", enabled = state.loaded && state.rulesReady && !state.locating) { open(Destination.ScheduleRules) }
        }
    },
    body = { input ->
        val display = LocalSchedulePresentation.current
        if (display != null && (display.visible != null || display.waiting)) {
            ScheduleExtension(display, input.padding, input.active)
        } else ScheduleScreen(
            { input.open(Destination.ScheduleCalendar) }, input.openCell,
            onOpenSources = { input.open(Destination.ScheduleSources) },
            contentPadding = input.padding, active = input.active,
        )
    },
)
