package com.sh1roko.sdjupocket.modules

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import com.sh1roko.sdjupocket.ui.screen.Destination

/** One visible tab. Saved section names belong to the window, never to the global catalog. */
internal class TabInput(
    val active: Boolean,
    val padding: PaddingValues,
    val section: MutableState<String?>,
    val open: (Destination) -> Unit,
    val openCell: (String) -> Unit,
)

/** Keep title actions and body together so neither can outlive the tab's registration. */
internal class TabContent(
    val actions: @Composable ((Destination) -> Unit) -> Unit,
    val body: @Composable (TabInput) -> Unit,
)
