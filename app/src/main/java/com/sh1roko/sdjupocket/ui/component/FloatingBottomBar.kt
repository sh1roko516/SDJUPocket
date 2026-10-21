package com.sh1roko.sdjupocket.ui.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.sh1roko.sdjupocket.ui.theme.LocalIsDarkTheme
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 类 Apple 风格的悬浮底栏（由 MainScreen 接线使用）。
 *
 * - floating = true：左右/底部留白 + 大圆角 + 阴影（悬浮态）；
 * - floating = false：贴底但可半透明（配合「模糊底栏」开关）；
 * - glass = true：液态玻璃配色（半透明 + 高光描边，API<31 自动提高不透明度降级）。
 */
@Composable
fun FloatingBottomBar(
    modifier: Modifier = Modifier,
    floating: Boolean = true,
    glass: Boolean = false,
    content: @Composable RowScope.() -> Unit,
) {
    val dark = LocalIsDarkTheme.current
    val shape = RoundedCornerShape(if (floating) 28.dp else 0.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(
                start = if (floating) 18.dp else 0.dp,
                end = if (floating) 18.dp else 0.dp,
                bottom = if (floating) 12.dp else 0.dp,
                top = if (floating) 0.dp else 0.dp,
            )
            .glassSurface(shape = shape, enabled = glass, darkTheme = dark)
            .height(64.dp)
            .padding(horizontal = if (floating) 6.dp else 10.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

/** 悬浮底栏的单个 tab（图标 + 文案，选中用主色）。 */
@Composable
fun RowScope.FloatingBottomBarItem(
    selected: Boolean,
    onClick: () -> Unit,
    icon: ImageVector,
    label: String,
) {
    val tint = if (selected) {
        MiuixTheme.colorScheme.primary
    } else {
        MiuixTheme.colorScheme.onSurfaceVariantSummary
    }
    Column(
        modifier = Modifier
            .weight(1f)
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = tint,
            modifier = Modifier.size(22.dp),
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = label,
            style = MiuixTheme.textStyles.footnote2,
            color = tint,
        )
    }
}
