package com.sh1roko.sdjupocket.ui.component

import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Back
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 二级页面返回按钮（Miuix TopAppBar 的 navigationIcon 槽位用） */
@Composable
fun BackAction(onBack: () -> Unit) {
    IconButton(onClick = onBack, modifier = Modifier.heightIn(min = 48.dp)) {
        Icon(MiuixIcons.Back, contentDescription = "返回", tint = MiuixTheme.colorScheme.onBackground)
    }
}

/** 标题栏刷新按钮（TopAppBar 的 actions 槽位用） */
@Composable
fun RefreshAction(refreshing: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    val style = MiuixTheme.textStyles.footnote1
    val reserve = with(LocalDensity.current) { (style.fontSize * 3f).toDp() }
    ActionLabel(if (refreshing) "刷新中" else "刷新", enabled && !refreshing, refreshing, onClick,
        reserve)
}

@Composable
fun TopBarAction(label: String, enabled: Boolean = true, busy: Boolean = false, onClick: () -> Unit) {
    ActionLabel(label, enabled && !busy, busy, onClick)
}

@Composable
private fun ActionLabel(
    label: String,
    enabled: Boolean,
    busy: Boolean,
    onClick: () -> Unit,
    reserve: Dp = 0.dp,
) {
    Box(
        modifier = Modifier
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .widthIn(min = reserve),
        contentAlignment = Alignment.Center,
    ) {
        if (reserve > 0.dp) {
            // A stable width keeps the title and adjacent buttons still while the label changes.
            AnimatedReading(label) { ActionText(it, enabled, busy && it == label) }
        } else {
            ActionText(label, enabled, busy)
        }
    }
}

@Composable
private fun ActionText(label: String, enabled: Boolean, busy: Boolean) {
    Text(
        text = label, maxLines = 1,
        modifier = Modifier.busyShine(busy),
        style = MiuixTheme.textStyles.footnote1,
        color = if (enabled || busy) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurfaceVariantSummary,
    )
}
