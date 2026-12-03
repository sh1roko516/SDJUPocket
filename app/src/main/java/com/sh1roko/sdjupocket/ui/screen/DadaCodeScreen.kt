package com.sh1roko.sdjupocket.ui.screen

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.sh1roko.sdjupocket.ui.component.PageContent
import com.sh1roko.sdjupocket.ui.util.KeepScreenOnBrightnessEffect
import com.sh1roko.sdjupocket.ui.util.QrCodeEncoder
import com.sh1roko.sdjupocket.ui.viewmodel.DadaViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Button
import com.sh1roko.sdjupocket.ui.component.AppCard
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 达达码页（M1）：真实数据来自 mportal 的 dada/getDadaQrcode，ZXing 本地生成二维码。
 * 60s 自动刷新 + 手动刷新；页面常亮 + 最大亮度。
 */
@Composable
fun DadaCodeScreen(
    contentPadding: PaddingValues = PaddingValues(),
    scrollUnderBottomBar: Boolean = false,
    active: Boolean = true,
    viewModel: DadaViewModel = viewModel(),
) {
    val state by viewModel.uiState.collectAsState()
    var resumed by remember { mutableStateOf(false) }
    if (active) {
        LifecycleResumeEffect(viewModel) {
            viewModel.startPolling()
            resumed = true
            onPauseOrDispose {
                resumed = false
                viewModel.stopPolling()
            }
        }
    }
    if (active && resumed) KeepScreenOnBrightnessEffect()

    var bitmap by remember(state.qrContent) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(state.qrContent) {
        val content = state.qrContent ?: return@LaunchedEffect
        bitmap = withContext(Dispatchers.Default) { QrCodeEncoder.encode(content) }
    }

    PageContent(
        insets = contentPadding,
        maxWidth = 440.dp,
        alignment = Alignment.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
        scrollUnderBottomBar = scrollUnderBottomBar,
    ) {
        Text(
            text = "校园卡付款码 · 请出示给商户扫码",
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        Spacer(modifier = Modifier.height(20.dp))

        val currentBitmap = bitmap.takeIf { active && resumed && state.qrContent != null }
        AppCard(insideMargin = PaddingValues(16.dp)) {
            when {
                currentBitmap != null -> Image(
                    bitmap = currentBitmap.asImageBitmap(),
                    contentDescription = "达达码二维码",
                    modifier = Modifier.size(280.dp),
                )

                state.error != null -> Text(
                    text = state.error.orEmpty(),
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.error,
                )

                else -> Text(
                    text = "加载中…",
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
        }

        Spacer(modifier = Modifier.height(18.dp))
        if (currentBitmap != null && state.error != null) {
            Text(
                text = state.error.orEmpty(),
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.error,
            )
            Spacer(modifier = Modifier.height(8.dp))
        }
        val status = when {
            currentBitmap != null -> "${state.secondsLeft} 秒后自动刷新"
            state.error != null -> "稍后自动重试"
            else -> null
        }
        status?.let { Text(
            text = it,
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        ) }
        Spacer(modifier = Modifier.height(10.dp))
        Button(
            onClick = { viewModel.refresh() },
            enabled = resumed && !state.loading,
        ) {
            Text(if (state.loading) "刷新中…" else "手动刷新")
        }
    }
}
