package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.sh1roko.sdjupocket.ui.component.CardFinish
import com.sh1roko.sdjupocket.data.model.ScheduleEntry
import com.sh1roko.sdjupocket.ui.component.cardBackdrop
import com.sh1roko.sdjupocket.ui.component.frostedFinish
import com.sh1roko.sdjupocket.ui.component.liquid.vibrancy
import com.sh1roko.sdjupocket.ui.component.LocalCardStyle
import com.sh1roko.sdjupocket.ui.theme.drawWallpaperBackground
import com.sh1roko.sdjupocket.ui.theme.rememberWallpaperBackground
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.drawBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop

private val LocalScheduleBackdrop = staticCompositionLocalOf<LayerBackdrop?> { null }

/** Record the wallpaper once in screen coordinates. Every course samples the same blurred layer. */
@Composable
internal fun BoxScope.ScheduleBackdrop(content: @Composable () -> Unit) {
    val style = LocalCardStyle.current
    val radius = style.blurRadius
    if (radius == null) {
        content()
        return
    }
    val wallpaper = rememberWallpaperBackground()
    val layer = rememberGraphicsLayer()
    val pixels = with(LocalDensity.current) { radius.toPx() }
    val effect = remember(pixels) { BlurEffect(pixels, pixels, TileMode.Clamp) }
    SideEffect { layer.renderEffect = effect }
    val backdrop = rememberLayerBackdrop(layer) {
        with(wallpaper) { drawWallpaperBackground(bitmap, opacity, backgroundColor) }
    }
    Spacer(Modifier.matchParentSize().layerBackdrop(backdrop))
    CompositionLocalProvider(LocalScheduleBackdrop provides backdrop, content = content)
}

/** Clip one backdrop per week to the occupied cells, including multi-slot courses. */
@Composable
internal fun BoxScope.CourseBlur(days: List<ScheduleDay>) {
    val backdrop = LocalScheduleBackdrop.current ?: return
    val style = LocalCardStyle.current
    if (style.effect == CardFinish.Liquid) return
    if (days.all { day -> day.cells.all { it.entry == null } }) return
    val density = LocalDensity.current
    val mask = remember(days, density) {
        val gap = with(density) { 1.dp.roundToPx().toFloat() }
        val radius = CornerRadius(with(density) { COURSE_RADIUS.toPx() })
        GenericShape { size, direction ->
            val width = size.width / days.size
            val height = size.height / ScheduleEntry.TIME_SLOTS.size
            days.forEachIndexed { index, day ->
                val column = if (direction == LayoutDirection.Ltr) index else days.lastIndex - index
                for (cell in day.cells) {
                    if (cell.entry == null) continue
                    val top = (cell.slot - 1) * height
                    addRoundRect(
                        RoundRect(
                            column * width + gap, top + gap,
                            (column + 1) * width - gap, top + cell.span * height - gap,
                            radius,
                        ),
                    )
                }
            }
        }
    }
    Spacer(
        Modifier.matchParentSize().drawBackdrop(
            backdrop = backdrop,
            shape = { mask },
            effects = { if (style.effect == CardFinish.Frosted) vibrancy() },
            onDrawSurface = { if (style.effect == CardFinish.Frosted) frostedFinish(style.strength) },
        ),
    )
}

// Each lens needs a rounded rectangle. Keep the expensive wallpaper blur shared across weeks.
@Composable
internal fun Modifier.courseLens(fill: Color): Modifier {
    val backdrop = LocalScheduleBackdrop.current ?: return this
    return padding(1.dp).cardBackdrop(
        backdrop = backdrop,
        shape = RoundedCornerShape(COURSE_RADIUS),
        style = LocalCardStyle.current,
        fill = fill,
        preBlurred = true,
    )
}
