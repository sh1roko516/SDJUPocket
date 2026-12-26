package com.sh1roko.sdjupocket.ui.util

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.sh1roko.sdjupocket.ui.theme.rememberWallpaperBackground

/** Covers scrolling content with the page background, from [solidDepth] to [depth] from the edge. */
@Composable
internal fun Modifier.wallpaperEdgeFade(
    edge: BarEdge,
    depth: Dp,
    solidDepth: Dp = 0.dp,
    water: (DrawScope.() -> Unit)? = null,
    // For a pinned row below the title, leave the upper part of the ink sample visible.
    bandTop: Dp? = null,
): Modifier {
    if (depth <= 0.dp) return this

    val wallpaper = rememberWallpaperBackground()
    val needsBackgroundLayer = water != null || (wallpaper.bitmap != null && wallpaper.opacity > 0f)
    val fromTop = edge == BarEdge.Top
    return drawWithCache {
        val stripDepth = depth.toPx().coerceAtMost(size.height)
        if (size.width <= 0f || stripDepth < 1f) return@drawWithCache onDrawWithContent { drawContent() }

        val opaqueDepth = solidDepth.toPx().coerceIn(0f, stripDepth - 1f)
        val band = if (fromTop) bandTop?.toPx()?.coerceIn(0f, opaqueDepth) else null
        val stripTop = if (fromTop) ((band ?: 0f) - 32.dp.toPx()).coerceAtLeast(0f) else size.height - stripDepth
        val stripBottom = if (fromTop) stripDepth else size.height
        val clear = wallpaper.backgroundColor.copy(alpha = 0f)
        val fade = if (band != null && band > stripTop) {
            Brush.verticalGradient(
                0f to clear,
                (band - stripTop) / (stripBottom - stripTop) to wallpaper.backgroundColor,
                (opaqueDepth - stripTop) / (stripBottom - stripTop) to wallpaper.backgroundColor,
                1f to clear,
                startY = stripTop, endY = stripBottom,
            )
        } else Brush.verticalGradient(
            0f to wallpaper.backgroundColor,
            0.28f to wallpaper.backgroundColor.copy(alpha = 0.82f),
            0.65f to wallpaper.backgroundColor.copy(alpha = 0.18f),
            1f to wallpaper.backgroundColor.copy(alpha = 0f),
            startY = if (fromTop) opaqueDepth else size.height - opaqueDepth,
            endY = if (fromTop) stripBottom else stripTop,
        )
        val topLeft = Offset(0f, stripTop)
        val stripSize = Size(size.width, stripBottom - stripTop)
        val bounds = Rect(topLeft, stripSize)
        val layerPaint = Paint()
        onDrawWithContent {
            drawContent()
            if (needsBackgroundLayer) {
                // Clip the layer without changing DrawScope.size, so wallpaper cropping and water match the page.
                clipRect(top = stripTop, bottom = stripBottom) {
                    drawIntoCanvas { canvas ->
                        canvas.saveLayer(bounds, layerPaint)
                        try {
                            drawBarWallpaper(wallpaper, water)
                            drawRect(fade, topLeft, stripSize, blendMode = BlendMode.DstIn)
                        } finally {
                            canvas.restore()
                        }
                    }
                }
            } else {
                drawRect(fade, topLeft, stripSize)
            }
        }
    }
}
