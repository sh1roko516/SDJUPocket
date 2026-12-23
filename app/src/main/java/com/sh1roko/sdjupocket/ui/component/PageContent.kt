package com.sh1roko.sdjupocket.ui.component

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.sh1roko.sdjupocket.ui.util.LocalInkBars

/** Match PageContent on screens with their own scrolling list or grid. */
internal fun Modifier.pageWidth() = fillMaxWidth()
    .wrapContentWidth(Alignment.CenterHorizontally)
    .widthIn(max = 680.dp)
    .fillMaxWidth()

@Composable
fun PageContent(
    insets: PaddingValues,
    maxWidth: Dp = 680.dp,
    alignment: Alignment = Alignment.TopCenter,
    horizontalAlignment: Alignment.Horizontal = Alignment.Start,
    scrollState: ScrollState = rememberScrollState(),
    scrollUnderBottomBar: Boolean = false,
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    content: @Composable ColumnScope.() -> Unit,
) {
    val bars = LocalInkBars.current
    // The payment tab can also scroll under its floating bar independently of ink.
    val scrollBottom = bars.bottom || scrollUnderBottomBar
    val direction = LocalLayoutDirection.current
    Box(
        modifier = Modifier.fillMaxSize().padding(
            start = insets.calculateStartPadding(direction),
            top = if (bars.top) 0.dp else insets.calculateTopPadding(),
            end = insets.calculateEndPadding(direction),
            bottom = if (scrollBottom) 0.dp else insets.calculateBottomPadding(),
        ),
        contentAlignment = alignment,
    ) {
        Column(
            modifier = Modifier.widthIn(max = maxWidth).fillMaxWidth()
                .verticalScroll(scrollState)
                .padding(
                    top = if (bars.top) insets.calculateTopPadding() else 0.dp,
                    bottom = if (scrollBottom) insets.calculateBottomPadding() else 0.dp,
                )
                .padding(contentPadding),
            horizontalAlignment = horizontalAlignment,
            verticalArrangement = verticalArrangement,
            content = content,
        )
    }
}
