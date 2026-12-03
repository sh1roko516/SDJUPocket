package com.sh1roko.sdjupocket.ui.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Composable
fun PageContent(
    insets: PaddingValues,
    maxWidth: Dp = 680.dp,
    alignment: Alignment = Alignment.TopCenter,
    horizontalAlignment: Alignment.Horizontal = Alignment.Start,
    scrollState: ScrollState = rememberScrollState(),
    scrollUnderBottomBar: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scrollBottomPadding = if (scrollUnderBottomBar) insets.calculateBottomPadding() else 0.dp
    val direction = LocalLayoutDirection.current
    Box(
        modifier = Modifier.fillMaxSize().padding(
            start = insets.calculateStartPadding(direction),
            top = insets.calculateTopPadding(),
            end = insets.calculateEndPadding(direction),
            bottom = insets.calculateBottomPadding() - scrollBottomPadding,
        ),
        contentAlignment = alignment,
    ) {
        Column(
            modifier = Modifier.widthIn(max = maxWidth).fillMaxWidth()
                .verticalScroll(scrollState)
                .padding(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 12.dp + scrollBottomPadding),
            horizontalAlignment = horizontalAlignment,
            verticalArrangement = Arrangement.Top,
            content = content,
        )
    }
}
