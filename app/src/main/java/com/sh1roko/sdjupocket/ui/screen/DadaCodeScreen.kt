package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sh1roko.sdjupocket.data.local.DadaStyle
import com.sh1roko.sdjupocket.data.model.EpayTransaction
import com.sh1roko.sdjupocket.ui.component.AppCard
import com.sh1roko.sdjupocket.ui.component.PageContent
import com.sh1roko.sdjupocket.ui.util.DadaBitmap
import com.sh1roko.sdjupocket.ui.util.DadaRenderer
import com.sh1roko.sdjupocket.ui.util.KeepScreenOnBrightnessEffect
import com.sh1roko.sdjupocket.ui.viewmodel.DadaViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.util.Locale

@Composable
fun DadaCodeScreen(
    contentPadding: PaddingValues = PaddingValues(),
    scrollUnderBottomBar: Boolean = false,
    active: Boolean = true,
    custom: DadaStyle? = null,
    viewModel: DadaViewModel = viewModel(),
) {
    val state by viewModel.uiState.collectAsState()
    var resumed by remember { mutableStateOf(false) }
    var plain by remember(custom, active) { mutableStateOf(false) }
    val style = if (plain || custom == null) DadaStyle() else custom
    if (active) {
        LifecycleResumeEffect(viewModel, custom?.receipts) {
            viewModel.startPolling(custom?.receipts ?: true)
            resumed = true
            onPauseOrDispose {
                resumed = false
                viewModel.stopPolling()
            }
        }
    }
    val showing = active && resumed && state.receipts.isEmpty()
    if (showing) KeepScreenOnBrightnessEffect()
    val visibleCode = state.qrContent.takeIf { showing }
    var image by remember(visibleCode, style) { mutableStateOf<DadaBitmap?>(null) }
    var failed by remember(visibleCode, style) { mutableStateOf(false) }
    LaunchedEffect(visibleCode, style) {
        val content = visibleCode ?: return@LaunchedEffect
        image = withContext(Dispatchers.Default) { DadaRenderer.render(content, style) }
        failed = image == null
    }

    PageContent(
        insets = contentPadding,
        maxWidth = 440.dp,
        alignment = Alignment.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
        scrollUnderBottomBar = scrollUnderBottomBar,
    ) {
        DadaHint("校园卡付款码 · 请出示给商户扫码")
        Spacer(Modifier.height(20.dp))
        val current = image
        val error = if (failed) "二维码生成失败，请刷新" else state.error
        Box(Modifier.size(312.dp), contentAlignment = Alignment.Center) {
            val content: @Composable () -> Unit = {
                if (current != null) {
                    Image(current.bitmap.asImageBitmap(), "达达码二维码", Modifier.size(280.dp))
                } else if (error != null) {
                    Text(error, color = MiuixTheme.colorScheme.error)
                } else if (showing) {
                    DadaHint("加载中…")
                }
            }
            if (style.transparent && current != null && !current.fallback) content()
            else AppCard(insideMargin = PaddingValues(16.dp)) { content() }
        }
        Spacer(Modifier.height(16.dp))
        val amount = state.balance?.let(::yuan) ?: "—"
        Text("校园卡余额  $amount", style = MiuixTheme.textStyles.title3)
        if (state.staleBalance) DadaHint(if (state.balance == null) "余额暂不可用" else "上次查询结果，余额更新失败")
        Spacer(Modifier.height(8.dp))
        when {
            current != null -> DadaHint("${state.secondsLeft} 秒后自动刷新")
            state.error != null -> DadaHint("稍后自动重试")
        }
        if (current?.fallback == true) DadaHint("样式未通过识别检查，已切回黑白码")
        if (state.receiptUnavailable) DadaHint("消费提醒暂不可用，正在重试")
        Spacer(Modifier.height(14.dp))
        Button(onClick = viewModel::refresh, enabled = showing && !state.loading) {
            Text(if (state.loading) "刷新中…" else "刷新")
        }
        if (custom != null && custom.copy(receipts = true, image = "") != DadaStyle()) {
            Spacer(Modifier.height(8.dp))
            Button(onClick = { plain = !plain }) {
                Text(if (plain) "恢复自定义样式" else "临时使用黑白码")
            }
        }
    }
    if (active && resumed) state.receipts.firstOrNull()?.let { ReceiptDialog(it, viewModel::dismissReceipt) }
}

@Composable
private fun DadaHint(text: String) {
    Text(text, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
}

private fun yuan(amount: Double) = "¥%.2f".format(Locale.ROOT, amount)

@Composable
private fun ReceiptDialog(row: EpayTransaction, dismiss: () -> Unit) {
    Dialog(onDismissRequest = dismiss) {
        Card(insideMargin = PaddingValues(24.dp)) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("校园卡消费已入账", style = MiuixTheme.textStyles.title3)
                Text(yuan(row.amount), style = MiuixTheme.textStyles.title1, color = MiuixTheme.colorScheme.primary)
                if (row.peer.isNotBlank()) Text(row.peer, maxLines = 3)
                DadaHint(row.date + "  " + row.time.chunked(2).joinToString(":"))
                DadaHint("来自校园卡流水，可能包含实体卡消费")
                Button(onClick = dismiss, modifier = Modifier.fillMaxWidth()) { Text("知道了") }
            }
        }
    }
}
