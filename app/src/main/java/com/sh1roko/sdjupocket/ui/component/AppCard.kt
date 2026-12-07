package com.sh1roko.sdjupocket.ui.component

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import com.sh1roko.sdjupocket.ui.theme.WallpaperSurface
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.blur
import top.yukonga.miuix.kmp.blur.drawBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.squircle.squircleClip

internal val supportsCardBlur: Boolean
    get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

internal data class CardStyle(val opacity: Float = 1f, val blurRadius: Dp? = null)

internal val LocalCardStyle = compositionLocalOf { CardStyle() }
private val LocalCardBackdrop = compositionLocalOf<LayerBackdrop?> { null }
internal val LocalCardMotion = staticCompositionLocalOf<Modifier> { Modifier }

/** Capture only the wallpaper. Cards and navigation chrome can then each sample their own layers. */
@Composable
internal fun BoxScope.CardWallpaper(
    visible: Boolean = true,
    reuseParentBackdrop: Boolean = false,
    content: @Composable () -> Unit,
) {
    val style = LocalCardStyle.current
    val parentBackdrop = LocalCardBackdrop.current
    val wallpaperBackdrop = if (visible && style.blurRadius != null && style.opacity < 1f &&
        !(reuseParentBackdrop && parentBackdrop != null)
    ) rememberLayerBackdrop() else null
    if (visible) {
        val modifier = Modifier.matchParentSize()
        WallpaperSurface(if (wallpaperBackdrop == null) modifier else modifier.layerBackdrop(wallpaperBackdrop))
    }
    CompositionLocalProvider(
        LocalCardBackdrop provides (wallpaperBackdrop ?: parentBackdrop),
        content = content,
    )
}

@Composable
internal fun AppCard(
    modifier: Modifier = Modifier,
    insideMargin: PaddingValues = CardDefaults.InsideMargin,
    content: @Composable ColumnScope.() -> Unit,
) {
    val defaultColors = CardDefaults.defaultColors()
    val fill = defaultColors.color.copy(alpha = LocalCardStyle.current.opacity)
    val blurModifier = cardBackdrop(RectangleShape, fill)
    val surface = modifier.then(LocalCardMotion.current)

    Card(
        modifier = if (blurModifier == null) surface else {
            surface.squircleClip(cornerRadius = CardDefaults.CornerRadius).then(blurModifier)
        },
        insideMargin = insideMargin,
        colors = CardDefaults.defaultColors(
            color = if (blurModifier == null) fill else Color.Transparent,
            contentColor = defaultColors.contentColor,
        ),
        content = content,
    )
}

/** The same background treatment as a card for compact surfaces with a different shape. */
@Composable
internal fun Modifier.cardSurface(color: Color, shape: Shape): Modifier {
    val fill = color.copy(alpha = LocalCardStyle.current.opacity)
    return then(cardBackdrop(shape, fill) ?: Modifier.background(fill, shape))
}

@Composable
private fun cardBackdrop(shape: Shape, fill: Color): Modifier? {
    val radius = LocalCardStyle.current.blurRadius ?: return null
    val backdrop = LocalCardBackdrop.current ?: return null
    return Modifier.drawBackdrop(
        backdrop = backdrop,
        shape = { shape },
        effects = { blur(radius.toPx(), radius.toPx()) },
        onDrawSurface = { drawRect(fill) },
    )
}
