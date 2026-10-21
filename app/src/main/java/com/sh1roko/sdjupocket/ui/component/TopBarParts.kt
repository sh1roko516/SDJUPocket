package com.sh1roko.sdjupocket.ui.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 二级页面返回按钮（Miuix TopAppBar 的 navigationIcon 槽位用） */
@Composable
fun BackAction(onBack: () -> Unit) {
    Text(
        text = "‹",
        fontSize = 26.sp,
        color = MiuixTheme.colorScheme.onBackground,
        modifier = Modifier
            .clickable(onClick = onBack)
            .padding(horizontal = 12.dp),
    )
}

/** 二级页面刷新按钮（TopAppBar 的 actions 槽位用） */
@Composable
fun RefreshAction(refreshing: Boolean, onClick: () -> Unit) {
    Text(
        text = if (refreshing) "刷新中" else "刷新",
        style = MiuixTheme.textStyles.footnote1,
        color = if (refreshing) MiuixTheme.colorScheme.onSurfaceVariantSummary else MiuixTheme.colorScheme.primary,
        modifier = Modifier
            .clickable(enabled = !refreshing, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    )
}
