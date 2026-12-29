package com.sh1roko.sdjupocket.modules

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sh1roko.sdjupocket.features.study.StudyRegistration
import com.sh1roko.sdjupocket.ui.component.RefreshAction
import com.sh1roko.sdjupocket.ui.component.TopBarAction
import com.sh1roko.sdjupocket.ui.screen.Destination
import com.sh1roko.sdjupocket.ui.screen.HomeworkSummary
import com.sh1roko.sdjupocket.ui.screen.moduleOwner
import com.sh1roko.sdjupocket.ui.screen.study.StudyScreen
import com.sh1roko.sdjupocket.ui.screen.study.StudyTab
import com.sh1roko.sdjupocket.ui.viewmodel.StudyUiState
import com.sh1roko.sdjupocket.ui.viewmodel.StudyViewModel

/** Only actual consumers create the model. Removing the tab leaves the account reader alive. */
@Composable
internal fun studyModel(): StudyViewModel = viewModel(moduleOwner(Builtin.Study))

/** Never pair a newly bound account with a frame retained by a previous collector. */
@Composable
internal fun StudyViewModel.currentStudyState(): StudyUiState {
    val epoch = bindingRevisions.collectAsState().value
    val frame = state.collectAsStateWithLifecycle().value
    return if (frame.bindingRevision == epoch && ownsBinding(epoch)) frame
    else StudyUiState(bindingRevision = epoch, accountBusy = true, accountMessage = "正在切换学习通账号…")
}

internal fun studyTab() = TabContent(
    actions = { open ->
        val model = studyModel()
        val state = model.currentStudyState()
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
    manual = { native ->
        val model = studyModel()
        SummaryRefresh(model.currentStudyState().refreshing) { allowed ->
            if (native) {
                // Native work is tied to the reader, not unrelated workspace or plugin changes.
                if (allowed()) model.refresh()
            } else model.refreshIf(allowed)
        }
    },
) { active ->
    val model = studyModel()
    if (active) LaunchedEffect(model) {
        model.linkChanges.collect { model.loadIfNeeded() }
    }
    val render: SummaryRenderer = { input ->
        HomeworkSummary(model.currentStudyState(), input.clock, input.options, input.open)
    }
    render
}
