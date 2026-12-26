package com.sh1roko.sdjupocket.ui.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.sh1roko.sdjupocket.BuildConfig
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** First load only. Keep existing results visible during a background refresh. */
@Composable
internal fun QueryStatusCard(
    subject: String,
    loading: Boolean,
    message: String?,
    onRetry: () -> Unit,
    onConfigure: (() -> Unit)? = null,
    debugControls: @Composable ColumnScope.() -> Unit = {},
) {
    var taps by remember { mutableIntStateOf(0) }
    val trigger = if (BuildConfig.DEBUG && taps < 5) Modifier.clickable { taps++ } else Modifier
    AppCard(Modifier.fillMaxWidth().then(trigger), insideMargin = PaddingValues(16.dp)) {
        Text(
            if (loading) "正在查询" + subject + "…" else "暂无" + subject + "数据",
            modifier = Modifier.busyShine(loading),
            style = MiuixTheme.textStyles.title3,
        )
        SettingsReveal(!loading) {
            Spacer(Modifier.height(6.dp))
            Text(message?.takeIf(String::isNotBlank) ?: "请检查网络后重试",
                style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                if (onConfigure != null) TopBarAction("检查配置", onClick = onConfigure)
                TopBarAction("重试", onClick = onRetry)
            }
        }
        if (BuildConfig.DEBUG && taps >= 5) debugControls()
    }
}
