package com.sh1roko.sdjupocket.ui.screen.academic

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.platform.LocalDensity
import android.graphics.Paint
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.collectLatest
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal val ListInset = 16.dp
internal val GuideWidth = 20.dp

private class GuideLabel {
    var section by mutableStateOf<PlanSection?>(null)
    val reveal = Animatable(0f)

    suspend fun show(next: PlanSection?) {
        if (next == null) {
            reveal.animateTo(0f, tween(145))
            section = null
        } else {
            if (section?.number != next.number) reveal.snapTo(0f)
            section = next
            reveal.animateTo(1f, tween(210))
        }
    }
}

/** Draw in viewport coordinates so a title can interrupt a line across multiple lazy items. */
@Composable
internal fun Modifier.planGuides(state: LazyListState, rows: List<PlanRow>, topInset: Dp): Modifier {
    val barHeight = with(LocalDensity.current) { topInset.roundToPx() }
    val byKey = remember(rows) { rows.associateBy { it.key } }
    val labels = remember { List(PLAN_LANES) { GuideLabel() } }
    labels.forEachIndexed { lane, label ->
        LaunchedEffect(state, byKey, lane, barHeight) {
            // Only a change of ancestor starts an animation. Scrolling within it just redraws.
            snapshotFlow {
                val layout = state.layoutInfo
                val origin = layout.viewportStartOffset + barHeight
                val first = layout.visibleItemsInfo.firstOrNull { it.offset <= origin && it.offset + it.size > origin }
                byKey[first?.key]?.parentAt(lane)
            }.collectLatest { label.show(it) }
        }
    }
    val colors = MiuixTheme.colorScheme
    val primary = colors.primary
    val rail = primary.copy(alpha = 0.28f)
    val ink = lerp(colors.onSurface, primary, 0.65f)
    val halo = colors.surface.copy(alpha = 1f).toArgb()
    return drawWithCache {
        val stroke = 1.5.dp.toPx()
        val anchor = 40.dp.toPx()
        val width = GuideWidth.toPx()
        val inset = ListInset.toPx()
        val gap = 5.dp.toPx()
        val stem = 12.dp.toPx()
        val travel = 4.dp.toPx()
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            textSize = minOf(10.5.sp.toPx(), 12.5.dp.toPx())
            color = ink.toArgb()
            setShadowLayer(1.8.dp.toPx(), 0f, 0f, halo)
        }
        val baseline = -(text.ascent() + text.descent()) / 2f
        val pitch = text.textSize * 1.28f
        val capacity = ((size.height - barHeight - 36.dp.toPx()) / pitch).toInt()
        val titles = mutableMapOf<String, List<String>>()
        val rtl = layoutDirection == LayoutDirection.Rtl
        fun start(distance: Float) = if (rtl) size.width - distance else distance

        onDrawBehind {
            val layout = state.layoutInfo
            val items = layout.visibleItemsInfo
            val origin = layout.viewportStartOffset
            clipRect {
                for (lane in 0 until PLAN_LANES) {
                    val x = start(inset + lane * width + 9.dp.toPx())
                    val edge = start(inset + (lane + 1) * width)
                    val label = labels[lane]
                    val parent = label.section
                    var begin = barHeight.toFloat()
                    var end = 0f
                    if (parent != null) {
                        for (item in items) {
                            if (item.offset + item.size <= origin + barHeight) continue
                            if (byKey[item.key]?.parentAt(lane) !== parent) {
                                if (end > 0f) break
                                continue
                            }
                            if (end == 0f) begin = (item.offset - origin).coerceAtLeast(barHeight).toFloat()
                            end = (item.offset + item.size - origin).toFloat()
                        }
                    }
                    val glyphs = parent?.module?.title?.let { titles.getOrPut(it) { verticalTitle(it, capacity) } }
                    val height = (glyphs?.size ?: 0) * pitch
                    // Fade with the remaining branch space as well, so a quick fling cannot leave
                    // the old label over the next group. The cut opens before the first glyph.
                    val room = ((end - begin - height - stem) / (stem * 2f)).coerceIn(0f, 1f)
                    val progress = if (glyphs.isNullOrEmpty()) 0f else label.reveal.value * room
                    val opacity = ((progress - 0.25f) / 0.75f).coerceIn(0f, 1f)
                    val top = begin + stem + gap
                    val center = top + height / 2f
                    val cut = (height / 2f + gap) * (progress * 4f).coerceAtMost(1f)
                    val stemEnd = if (progress > 0f) minOf(end, top + height + stem + gap) else 0f

                    clipRect(
                        top = center - cut,
                        bottom = center + cut,
                        clipOp = ClipOp.Difference,
                    ) {
                        for (item in items) {
                            val row = byKey[item.key] ?: continue
                            if (lane >= row.lanes || item.size == 0) continue
                            val here = lane == row.lanes - 1
                            val continues = if (here) {
                                (lane..row.levels.lastIndex).any { row.levels[it] }
                            } else row.levels[lane]
                            val y = (item.offset - origin).toFloat()
                            val lineEnd = when {
                                continues -> y + item.size
                                here -> y + anchor
                                else -> y
                            }
                            val extend = if (y + item.size > begin) stemEnd else 0f
                            val stop = minOf(y + item.size, maxOf(lineEnd, extend))
                            if (stop > y) drawLine(rail, Offset(x, y), Offset(x, stop), stroke)
                            if (here && item.size >= anchor) {
                                val point = Offset(x, y + anchor)
                                val appear = ((item.size - anchor) / 16.dp.toPx()).coerceIn(0f, 1f)
                                drawLine(rail, point, Offset(edge, point.y), stroke, StrokeCap.Round, alpha = appear)
                                drawCircle(primary, (if (row.course != null) 2.dp else 3.5.dp).toPx() * appear, point)
                            }
                        }
                    }
                    if (opacity > 0f && glyphs != null) {
                        text.alpha = (opacity * 218).roundToInt()
                        val firstBaseline = top + pitch / 2f + baseline - (1f - opacity) * travel
                        glyphs.forEachIndexed { index, glyph ->
                            drawContext.canvas.nativeCanvas.drawText(glyph, x, firstBaseline + index * pitch, text)
                        }
                    }
                }
            }
        }
    }
}
