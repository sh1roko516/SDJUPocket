package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/** 更多 tab（占位） */
@Composable
fun MoreScreen(modifier: Modifier = Modifier) {
    PlaceholderPage(
        title = "更多",
        subtitle = "M0 占位页 · 后续接入设置 / 关于",
        modifier = modifier,
    )
}
