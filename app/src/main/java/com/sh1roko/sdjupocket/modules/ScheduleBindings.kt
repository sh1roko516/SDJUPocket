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
import com.sh1roko.sdjupocket.data.model.AcademicTerm
import com.sh1roko.sdjupocket.data.model.campusTimeZone
import com.sh1roko.sdjupocket.di.ServiceLocator
import com.sh1roko.sdjupocket.features.schedule.ScheduleDays
import com.sh1roko.sdjupocket.school.SchoolSources
import com.sh1roko.sdjupocket.ui.screen.ClockSummary
import com.sh1roko.sdjupocket.ui.screen.TodayScheduleCard
import com.sh1roko.sdjupocket.ui.screen.moduleOwner
import com.sh1roko.sdjupocket.ui.viewmodel.CourseDays
import com.sh1roko.sdjupocket.ui.viewmodel.ScheduleOverviewViewModel
import com.sh1roko.sdjupocket.ui.viewmodel.ScheduleViewModel
import com.sh1roko.sdjupocket.workspace.WorkspaceCard
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** Keep a rotation's editor, but discard its draft after a school switch or a foreign restore.
 * Compose does not validate rememberSaveable inputs when restoring a saved value. */
@Composable
internal fun rememberSchoolKey(visit: SchoolSources.Visit<*>): String {
    val id = visit.source.id.value
    val saver = remember(id) {
        Saver<String, String>(
            save = { "$id/$it" },
            restore = { value -> value.substringAfter('/').takeIf { value.startsWith("$id/") && it.isNotEmpty() } },
        )
    }
    return rememberSaveable(visit, saver = saver) { UUID.randomUUID().toString() }
}

private val windowTermSaver = Saver<ScheduleViewModel.WindowTerm, String>(
    save = { it.selected?.key },
    restore = { ScheduleViewModel.WindowTerm(AcademicTerm.parseKey(it)) },
)

/** Restore the editor's term before the first composition, without opening an unused week page. */
@Composable
internal fun rememberScheduleFactory(activation: Any?, revision: Int): ViewModelProvider.Factory {
    val term = rememberSaveable(activation, revision, saver = windowTermSaver) { ScheduleViewModel.WindowTerm() }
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
    val today by remember(clock) { derivedStateOf { clock.value.atZone(campusTimeZone).toLocalDate() } }
    if (active) LaunchedEffect(lifecycle, model, demand, today) {
        val dates = ScheduleDays(today, demand.offsets, demand.clockWeek)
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
            TodayScheduleCard(day, input.clock, input.options, { feed.open(date) }, input.offset == 1)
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
        val calendar = if (input.options[OverviewOption.Week]) input.courses?.visible()?.calendar else null
        ClockSummary(input.inView, calendar, input.options)
    }
    render
}
