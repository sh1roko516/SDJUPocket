package com.sh1roko.sdjupocket.modules

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sh1roko.sdjupocket.ui.screen.CampusCardSummary
import com.sh1roko.sdjupocket.ui.screen.Destination
import com.sh1roko.sdjupocket.ui.screen.ElectricitySummary
import com.sh1roko.sdjupocket.ui.screen.moduleOwner
import com.sh1roko.sdjupocket.ui.viewmodel.CardSummaryViewModel
import com.sh1roko.sdjupocket.ui.viewmodel.ElectricitySummaryViewModel

@Composable
private fun powerModel() = viewModel<ElectricitySummaryViewModel>(moduleOwner(Builtin.Electricity))

@Composable
private fun cardModel() = viewModel<CardSummaryViewModel>(moduleOwner(Builtin.Card))

internal fun electricitySummary() = SummaryContent(
    destination = Destination.Electricity,
    manual = {
        val model = powerModel()
        SummaryRefresh(key(model) { model.uiState.collectAsState() }.value.loading) { allowed ->
            if (allowed()) model.load(true)
        }
    },
) { active ->
    val model = powerModel()
    if (active) LifecycleResumeEffect(model) {
        model.show()
        onPauseOrDispose { model.hide() }
    }
    val state = key(model) { model.uiState.collectAsState() }
    val render: SummaryRenderer = { input ->
        ElectricitySummary(Modifier, state.value, input.options, input.open)
    }
    render
}

internal fun campusCardSummary() = SummaryContent(
    destination = Destination.Card,
    manual = {
        val model = cardModel()
        SummaryRefresh(key(model) { model.uiState.collectAsState() }.value.loading) { allowed ->
            if (allowed()) model.load(true)
        }
    },
) { active ->
    val model = cardModel()
    if (active) LifecycleResumeEffect(model) {
        model.show()
        onPauseOrDispose { model.hide() }
    }
    val state = key(model) { model.uiState.collectAsState() }
    val render: SummaryRenderer = { input ->
        CampusCardSummary(Modifier, state.value, input.options, input.open)
    }
    render
}
