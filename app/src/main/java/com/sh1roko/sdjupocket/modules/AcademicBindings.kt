package com.sh1roko.sdjupocket.modules

import androidx.compose.ui.graphics.vector.ImageVector
import com.sh1roko.sdjupocket.data.local.OverviewItem
import com.sh1roko.sdjupocket.features.academic.AcademicRegistration
import com.sh1roko.sdjupocket.features.academic.AcademicRegistration.Page
import com.sh1roko.sdjupocket.features.academic.AcademicRegistration.Summary
import com.sh1roko.sdjupocket.platform.api.ReaderPage
import com.sh1roko.sdjupocket.ui.screen.Destination
import com.sh1roko.sdjupocket.ui.screen.academic.AcademicScreen
import com.sh1roko.sdjupocket.ui.theme.TabStudyIcon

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
