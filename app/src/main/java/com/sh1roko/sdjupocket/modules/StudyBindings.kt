package com.sh1roko.sdjupocket.modules

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sh1roko.sdjupocket.features.study.StudyRegistration
import com.sh1roko.sdjupocket.ui.component.RefreshAction
import com.sh1roko.sdjupocket.ui.component.TopBarAction
import com.sh1roko.sdjupocket.ui.screen.Destination
import com.sh1roko.sdjupocket.ui.screen.HomeworkSummary
import com.sh1roko.sdjupocket.ui.screen.moduleOwner
import com.sh1roko.sdjupocket.ui.screen.study.StudyScreen
import com.sh1roko.sdjupocket.ui.screen.study.StudyTab
import com.sh1roko.sdjupocket.ui.viewmodel.StudyViewModel

/** Only actual consumers create the model. Removing the tab leaves the account reader alive. */
@Composable
internal fun studyModel(): StudyViewModel = viewModel(moduleOwner(Builtin.Study))

internal fun studyTab() = TabContent(
    actions = { open ->
        val model = studyModel()
        val state = model.state.collectAsState().value
        RefreshAction(
            refreshing = state.refreshing,
            enabled = state.connected && !state.accountBusy,
            onClick = model::refresh,
        )
        TopBarAction("账号") { open(Destination.StudyAccount) }
    },
    body = { input ->
        val section = input.section
        StudyScreen(
            active = input.active,
            contentPadding = input.padding,
            viewModel = studyModel(),
            tab = StudyTab.entries.firstOrNull { it.name == section.value } ?: StudyTab.Homework,
            onSelectTab = { section.value = it.name },
            onOpenAccount = { input.open(Destination.StudyAccount) },
        )
    },
)

internal fun homeworkSummary() = SummaryContent(
    tab = StudyRegistration.View.tab,
    usesClock = true,
    manual = {
        val model = studyModel()
        SummaryRefresh(model.state.collectAsState().value.refreshing) { allowed ->
            if (allowed()) model.refresh()
        }
    },
) { active ->
    val model = studyModel()
    if (active) LaunchedEffect(model) {
        model.linkChanges.collect { model.loadIfNeeded() }
    }
    val render: SummaryRenderer = { input ->
        HomeworkSummary(model.state.collectAsState().value, input.clock, input.options, input.open)
    }
    render
}
