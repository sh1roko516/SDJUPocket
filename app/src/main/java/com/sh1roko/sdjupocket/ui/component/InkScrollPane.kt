package com.sh1roko.sdjupocket.ui.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.LocalLayoutDirection

/**
 * Measure pinned controls first, then give the scrollable its full height on the first frame.
 * Only the controls occlude the list. The bar above them still samples the scrolling content.
 */
@Composable
internal fun InkScrollPane(
    insets: PaddingValues,
    modifier: Modifier = Modifier,
    header: @Composable () -> Unit = {},
    content: @Composable (PaddingValues) -> Unit,
) {
    val direction = LocalLayoutDirection.current
    SubcomposeLayout(
        Modifier.fillMaxSize().padding(
            start = insets.calculateStartPadding(direction),
            end = insets.calculateEndPadding(direction),
        ).then(modifier),
    ) { bounds ->
        val top = insets.calculateTopPadding().roundToPx()
        val bottom = insets.calculateBottomPadding()
        val controls = subcompose("controls") {
            // A tap on empty space between the controls must not reach a covered list item.
            Box(Modifier.pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }) {
                header()
            }
        }.single().measure(bounds.copy(minHeight = 0, maxHeight = (bounds.maxHeight - top).coerceAtLeast(0)))
        val start = top + controls.height
        val padding = PaddingValues(top = start.toDp(), bottom = bottom)
        val viewport = subcompose("viewport") {
            val mask = if (controls.height == 0) Modifier else Modifier.drawWithContent {
                clipRect(top = top.toFloat(), bottom = start.toFloat(), clipOp = ClipOp.Difference) {
                    this@drawWithContent.drawContent()
                }
            }
            Box(Modifier.fillMaxSize().then(mask)) { content(padding) }
        }.single().measure(bounds)
        layout(bounds.maxWidth, bounds.maxHeight) {
            viewport.placeRelative(0, 0)
            controls.placeRelative(0, top)
        }
    }
}
