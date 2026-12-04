package com.sh1roko.sdjupocket.ui.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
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
import com.sh1roko.sdjupocket.data.local.SettingsStore
import com.sh1roko.sdjupocket.ui.theme.pageBackgroundColor
import com.sh1roko.sdjupocket.ui.util.BarEdge
import com.sh1roko.sdjupocket.ui.util.BlurredBar
import com.sh1roko.sdjupocket.ui.util.InkBars
import com.sh1roko.sdjupocket.ui.util.InkContentHost
import com.sh1roko.sdjupocket.ui.util.LocalInkBars
import com.sh1roko.sdjupocket.ui.util.rememberBarBackdrops
import com.sh1roko.sdjupocket.ui.util.supportsInkBars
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
    val canBlur = supportsInkBars
    // Detail bars stay docked; floating modes still take precedence over their paired blur toggles.
    val blurTop = canBlur && settings.blurTopBar && !settings.floatingTopBar
    val blurBottom = canBlur && settings.blurBottomBar && !settings.floatingBottomBar &&
        systemInsets.getBottom(LocalDensity.current) > 0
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
                // Only cover the system inset; details do not have a tab bar.
                BlurredBar(backdrops, BarEdge.Bottom, hairline = false) {
                    Box(Modifier.fillMaxWidth().windowInsetsPadding(systemInsets.only(WindowInsetsSides.Bottom)))
                }
            }
        },
    ) { insets ->
        CompositionLocalProvider(LocalInkBars provides InkBars(top = blurTop, bottom = blurBottom)) {
            InkContentHost(backdrops) { content(insets) }
        }
    }
}
