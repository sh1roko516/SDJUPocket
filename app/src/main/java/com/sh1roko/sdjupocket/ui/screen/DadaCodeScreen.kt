package com.sh1roko.sdjupocket.ui.screen

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sh1roko.sdjupocket.ui.util.KeepScreenOnBrightnessEffect
import com.sh1roko.sdjupocket.ui.util.QrCodeEncoder
import com.sh1roko.sdjupocket.ui.viewmodel.DadaViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 达达码页（M1）：真实数据来自 mportal 的 dada/getDadaQrcode，ZXing 本地生成二维码。
 * 60s 自动刷新 + 手动刷新；页面常亮 + 最大亮度。
 */
@Composable
fun DadaCodeScreen(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
    active: Boolean = true,
    viewModel: DadaViewModel = viewModel(),
) {
    val state by viewModel.uiState.collectAsState()
    if (active) KeepScreenOnBrightnessEffect()

    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(state.qrContent) {
        bitmap = null
        val content = state.qrContent ?: return@LaunchedEffect
        bitmap = withContext(Dispatchers.Default) { QrCodeEncoder.encode(content) }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(contentPadding)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = "校园卡付款码 · 请出示给商户扫码",
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        Spacer(modifier = Modifier.height(20.dp))

        val currentBitmap = bitmap.takeIf { state.qrContent != null }
        Card(insideMargin = PaddingValues(16.dp)) {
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
        Text(
            text = if (state.qrContent == null && state.error != null) {
                "获取失败，将自动重试"
            } else {
                state.secondsLeft.toString() + "s 后自动刷新"
            },
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        Spacer(modifier = Modifier.height(10.dp))
        Button(
            onClick = { viewModel.refresh() },
            enabled = !state.loading,
        ) {
            Text(if (state.loading) "刷新中…" else "手动刷新")
        }
    }
}
