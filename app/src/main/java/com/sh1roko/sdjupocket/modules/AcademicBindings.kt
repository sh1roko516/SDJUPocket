package com.sh1roko.sdjupocket.modules

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sh1roko.sdjupocket.data.local.OverviewItem
import com.sh1roko.sdjupocket.features.academic.AcademicRegistration
import com.sh1roko.sdjupocket.features.academic.AcademicRegistration.Page
import com.sh1roko.sdjupocket.features.academic.AcademicRegistration.Summary
import com.sh1roko.sdjupocket.platform.api.ReaderPage
import com.sh1roko.sdjupocket.ui.screen.Destination
import com.sh1roko.sdjupocket.ui.screen.ExamSummary
import com.sh1roko.sdjupocket.ui.screen.PlanSummaryCard
import com.sh1roko.sdjupocket.ui.screen.academic.AcademicScreen
import com.sh1roko.sdjupocket.ui.screen.moduleOwner
import com.sh1roko.sdjupocket.ui.theme.TabStudyIcon
import com.sh1roko.sdjupocket.ui.viewmodel.AcademicColumn
import com.sh1roko.sdjupocket.ui.viewmodel.AcademicState
import com.sh1roko.sdjupocket.ui.viewmodel.AcademicViewModel

internal val Page.destination get() = when (this) {
    Page.Results -> Destination.ExamsAndGrades
    Page.Plan -> Destination.TrainingPlan
}

internal fun Page.binding(defaultIcon: () -> ImageVector): ReaderPage<ImageVector, DetailContent> =
    ReaderPage(
        reader = AcademicRegistration.reader,
        key = key,
        title = title,
        subtitle = subtitle,
        position = position,
        action = action,
        icon = if (this == Page.Plan) ({ TabStudyIcon }) else defaultIcon,
    ) { active, back ->
        AcademicScreen(plan = this == Page.Plan, active = active, onBack = back)
    }

internal val Summary.item get() = when (this) {
    Summary.Exams -> OverviewItem.Exams
    Summary.Progress -> OverviewItem.Plan
}

internal fun Summary.content() = when (this) {
    Summary.Exams -> bind(AcademicViewModel::exams, usesClock = true) { state, input ->
        ExamSummary(state, input.clock, input.options, input.open)
    }
    Summary.Progress -> bind(AcademicViewModel::plan) { state, input ->
        PlanSummaryCard(state, input.options, input.open)
    }
}

private fun <T : Any> Summary.bind(
    select: (AcademicViewModel) -> AcademicColumn<T>,
    usesClock: Boolean = false,
    display: @Composable (AcademicState<T>, SummaryInput) -> Unit,
): SummaryContent {
    // Resolve at composition time so all instances in this window use its current module store.
    val column: @Composable () -> AcademicColumn<T> = {
        select(viewModel<AcademicViewModel>(moduleOwner(Builtin.Academic)))
    }
    return SummaryContent(
        destination = page.destination,
        usesClock = usesClock,
        manual = {
            val feed = column()
            SummaryRefresh(feed.state.collectAsState().value.loading, feed::refreshIf)
        },
    ) { active ->
        val feed = column()
        if (active) LaunchedEffect(feed) { feed.observe() }
        // Exiting lazy rows must not resolve a new owner after the module was disabled.
        val state = feed.state
        val render: SummaryRenderer = { input -> display(state.collectAsState().value, input) }
        render
    }
}
