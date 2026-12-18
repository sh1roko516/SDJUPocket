package com.sh1roko.sdjupocket.ui.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.sh1roko.sdjupocket.data.local.SettingsStore
import com.sh1roko.sdjupocket.ui.theme.pageBackgroundColor
import com.sh1roko.sdjupocket.ui.util.BarEdge
import com.sh1roko.sdjupocket.ui.util.BlurredBar
import com.sh1roko.sdjupocket.ui.util.InkBars
import com.sh1roko.sdjupocket.ui.util.InkContentHost
import com.sh1roko.sdjupocket.ui.util.LocalInkBars
import com.sh1roko.sdjupocket.ui.util.rememberBarBackdrops
import com.sh1roko.sdjupocket.ui.util.supportsInkBars
import com.sh1roko.sdjupocket.ui.util.wallpaperEdgeFade
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar

/** [water] is drawn behind the page and into the clear-water sample, never into the ink layer. */
@Composable
internal fun InkScaffold(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit = {},
    water: (DrawScope.() -> Unit)? = null,
    content: @Composable (PaddingValues) -> Unit,
) {
    val settings by SettingsStore.get(LocalContext.current).settings.collectAsState()
    val systemInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    val density = LocalDensity.current
    val topInset = with(density) { systemInsets.getTop(this).toDp() }
    val bottomInset = with(density) { systemInsets.getBottom(this).toDp() }
    val hasBottomInset = bottomInset > 0.dp
    val canBlur = supportsInkBars
    // Detail bars stay docked; floating modes still take precedence over their paired blur toggles.
    val blurTop = canBlur && settings.blurTopBar && !settings.floatingTopBar &&
        settings.topBarBlurStrength > 0
    val blurBottom = canBlur && settings.blurBottomBar && !settings.floatingBottomBar &&
        settings.bottomBarBlurStrength > 0 && hasBottomInset
    val fadeBottom = hasBottomInset && !blurBottom
    val bottomHeight = if (fadeBottom) maxOf(bottomInset, 40.dp) else bottomInset
    val backdrops = rememberBarBackdrops(ink = blurTop || blurBottom, glass = false, water = water)
    val topBar: @Composable () -> Unit = {
        SmallTopAppBar(
            title = title,
            color = Color.Transparent,
            navigationIcon = { BackAction(onBack) },
            actions = actions,
        )
    }
    Scaffold(
        modifier = modifier.fillMaxSize().then(if (water == null) Modifier else Modifier.drawBehind(water)),
        containerColor = if (water == null) pageBackgroundColor() else Color.Transparent,
        contentWindowInsets = systemInsets,
        topBar = {
            if (blurTop) BlurredBar(backdrops, BarEdge.Top, content = topBar) else topBar()
        },
        bottomBar = {
            if (blurBottom) {
                BlurredBar(backdrops, BarEdge.Bottom) {
                    Box(Modifier.fillMaxWidth().height(bottomHeight))
                }
            } else if (fadeBottom) {
                // Reserve the soft edge as scrollable end padding, even with no visible controls.
                Box(Modifier.fillMaxWidth().height(bottomHeight))
            }
        },
    ) { insets ->
        // The title stays docked while the content can scroll into its fade or blur.
        CompositionLocalProvider(LocalInkBars provides InkBars(top = true, bottom = hasBottomInset)) {
            var edgeFade: Modifier = Modifier
            if (!blurTop) {
                val topHeight = insets.calculateTopPadding()
                edgeFade = edgeFade.wallpaperEdgeFade(
                    edge = BarEdge.Top,
                    depth = topHeight + 36.dp,
                    solidDepth = maxOf(topInset, topHeight),
                    water = water,
                )
            }
            if (fadeBottom) {
                edgeFade = edgeFade.wallpaperEdgeFade(
                    edge = BarEdge.Bottom,
                    depth = bottomHeight,
                    solidDepth = bottomInset * 0.4f,
                    water = water,
                )
            }
            InkContentHost(backdrops, modifier = edgeFade) {
                if (water == null) content(insets) else CardBackground(water) { content(insets) }
            }
        }
    }
}
