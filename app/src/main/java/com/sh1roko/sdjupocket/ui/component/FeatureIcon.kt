package com.sh1roko.sdjupocket.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.sh1roko.sdjupocket.ui.theme.LocalIsDarkTheme
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.basic.ArrowRight
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal enum class FeatureAccent(val light: Color, val dark: Color) {
    Study(Color(0xFF205DB3), Color(0xFF8AB8FF)),
    Electricity(Color(0xFF8A5509), Color(0xFFEDBB69)),
    Wallet(Color(0xFF176D59), Color(0xFF7DD9BD)),
    Appearance(Color(0xFF6842A9), Color(0xFFC4AEFF)),
    Settings(Color(0xFF53627D), Color(0xFFAFBDD6)),
}

@Composable
internal fun FeatureIcon(icon: ImageVector, accent: FeatureAccent) {
    val dark = LocalIsDarkTheme.current
    val tint = if (dark) accent.dark else accent.light
    Box(
        modifier = Modifier.size(36.dp)
            .background(tint.copy(alpha = if (dark) 0.17f else 0.11f), RoundedCornerShape(11.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp), tint = tint)
    }
}

@Composable
internal fun FeatureCardHeader(
    title: String,
    icon: ImageVector,
    accent: FeatureAccent,
    navigates: Boolean = false,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FeatureIcon(icon, accent)
        Text(title, modifier = Modifier.weight(1f), style = MiuixTheme.textStyles.title4)
        if (navigates) {
            Icon(
                MiuixIcons.Basic.ArrowRight,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
    }
}
