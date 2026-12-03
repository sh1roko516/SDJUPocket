package com.sh1roko.sdjupocket.ui.component

import android.os.Build
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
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

internal data class CardBlurStyle(val radius: Dp, val wallpaperOpacity: Float)

internal val LocalCardBlurStyle = compositionLocalOf<CardBlurStyle?> { null }
private val LocalCardBackdrop = compositionLocalOf<LayerBackdrop?> { null }

/** Capture only the wallpaper. Cards and navigation chrome can then each sample their own layers. */
@Composable
internal fun BoxScope.CardWallpaper(
    visible: Boolean = true,
    content: @Composable () -> Unit,
) {
    val wallpaperBackdrop = if (visible && LocalCardBlurStyle.current != null) rememberLayerBackdrop() else null
    if (visible) {
        val modifier = Modifier.matchParentSize()
        WallpaperSurface(if (wallpaperBackdrop == null) modifier else modifier.layerBackdrop(wallpaperBackdrop))
    }
    CompositionLocalProvider(
        LocalCardBackdrop provides (wallpaperBackdrop ?: LocalCardBackdrop.current),
        content = content,
    )
}

@Composable
internal fun AppCard(
    modifier: Modifier = Modifier,
    insideMargin: PaddingValues = CardDefaults.InsideMargin,
    content: @Composable ColumnScope.() -> Unit,
) {
    val style = LocalCardBlurStyle.current
    val backdrop = LocalCardBackdrop.current
    val defaultColors = CardDefaults.defaultColors()
    val blurModifier = if (backdrop != null && style != null) {
        val tint = defaultColors.color.copy(alpha = 0.46f + style.wallpaperOpacity * 0.32f)
        Modifier
            .squircleClip(cornerRadius = CardDefaults.CornerRadius)
            .drawBackdrop(
                backdrop = backdrop,
                shape = { RectangleShape },
                effects = { blur(style.radius.toPx(), style.radius.toPx()) },
                onDrawSurface = { drawRect(tint) },
            )
    } else null

    Card(
        modifier = if (blurModifier == null) modifier else modifier.then(blurModifier),
        insideMargin = insideMargin,
        colors = if (blurModifier == null) defaultColors else {
            CardDefaults.defaultColors(color = Color.Transparent, contentColor = defaultColors.contentColor)
        },
        content = content,
    )
}
