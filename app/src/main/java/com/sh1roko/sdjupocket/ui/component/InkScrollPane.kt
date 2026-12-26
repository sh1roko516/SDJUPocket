package com.sh1roko.sdjupocket.ui.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.dp
import com.sh1roko.sdjupocket.ui.util.BarEdge
import com.sh1roko.sdjupocket.ui.util.wallpaperEdgeFade

/** Measure the controls before laying out the list. Keep the wallpaper mask in window coordinates. */
@Composable
internal fun InkScrollPane(
    insets: PaddingValues,
    modifier: Modifier = Modifier,
    header: @Composable () -> Unit = {},
    content: @Composable (PaddingValues) -> Unit,
) {
    val direction = LocalLayoutDirection.current
    val panel = Modifier.padding(
        start = insets.calculateStartPadding(direction),
        end = insets.calculateEndPadding(direction),
    ).then(modifier)
    SubcomposeLayout(Modifier.fillMaxSize()) { bounds ->
        val top = insets.calculateTopPadding().roundToPx()
        val bottom = insets.calculateBottomPadding()
        val controls = subcompose("controls") {
            // A tap on empty space between the controls must not reach a covered list item.
            Box(panel.pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }) {
                header()
            }
        }.single().measure(bounds.copy(minHeight = 0, maxHeight = (bounds.maxHeight - top).coerceAtLeast(0)))
        val start = top + controls.height
        val padding = PaddingValues(top = start.toDp(), bottom = bottom)
        val viewport = subcompose("viewport") {
            // Feather the list on both sides of the controls. The ink bar can still sample
            // the list above them, without exposing a second hard slice of the same card.
            val mask = if (controls.height == 0) Modifier else Modifier.wallpaperEdgeFade(
                edge = BarEdge.Top,
                depth = start.toDp() + 12.dp,
                solidDepth = start.toDp(),
                bandTop = top.toDp(),
            )
            Box(Modifier.fillMaxSize().then(mask).then(panel)) { content(padding) }
        }.single().measure(bounds)
        layout(bounds.maxWidth, bounds.maxHeight) {
            viewport.placeRelative(0, 0)
            controls.placeRelative(0, top)
        }
    }
}
