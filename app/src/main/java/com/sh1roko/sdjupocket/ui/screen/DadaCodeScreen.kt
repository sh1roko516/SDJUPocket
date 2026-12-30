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
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.ui.component.AnimatedDetailPage
import com.sh1roko.sdjupocket.ui.component.InkScaffold
import com.sh1roko.sdjupocket.ui.component.TopBarAction
import com.sh1roko.sdjupocket.ui.viewmodel.SettingsViewModel
import com.sh1roko.sdjupocket.ui.component.BusyButtonText
import com.sh1roko.sdjupocket.ui.component.LoadingHint
import com.sh1roko.sdjupocket.ui.component.MetricText
import com.sh1roko.sdjupocket.ui.component.resultEntrance
import com.sh1roko.sdjupocket.ui.viewmodel.DadaUiState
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

/** A shortcut leaves the current tab mounted, including its scroll and calendar position. */
@Composable
internal fun QuickPaymentScreen(active: Boolean, back: () -> Unit) {
    val settings: SettingsViewModel = viewModel(moduleOwner(Builtin.Host))
    var editing by remember { mutableStateOf(false) }
    val closeEditor = { editing = false }
    AnimatedDetailPage(
        target = editing, isDetail = { it }, previousPage = { false }, active = active,
        label = "temporary payment style", onBack = closeEditor,
    ) { editor ->
        if (editor) {
            DadaStyleScreen(closeEditor, active && editing)
        } else {
            InkScaffold("达达码", back, actions = {
                TopBarAction("自定义", enabled = active && !editing) { editing = true }
            }) { padding ->
                val current by settings.settings.collectAsState()
                DadaCodeScreen(contentPadding = padding, custom = current.dada, active = active && !editing)
            }
        }
    }
}

@Composable
fun DadaCodeScreen(
    contentPadding: PaddingValues = PaddingValues(),
    scrollUnderBottomBar: Boolean = false,
    active: Boolean = true,
    custom: DadaStyle? = null,
    viewModel: DadaViewModel = viewModel(),
) {
    // A retained tab must never reuse a previous owner's bitmap, dialog or collected frame.
    key(viewModel) {
        PaymentContent(viewModel, custom, active, contentPadding, scrollUnderBottomBar)
    }
}

@Composable
private fun PaymentContent(
    viewModel: DadaViewModel,
    custom: DadaStyle?,
    active: Boolean,
    contentPadding: PaddingValues,
    scrollUnderBottomBar: Boolean,
) {
    var resumed by remember { mutableStateOf(false) }
    var plain by remember(custom, active) { mutableStateOf(false) }
    val style = if (plain || custom == null) DadaStyle() else custom
    if (active) {
        LifecycleResumeEffect(viewModel, custom?.receipts) {
            viewModel.startPolling(custom?.receipts ?: true)
            resumed = viewModel.current()
            onPauseOrDispose {
                resumed = false
                viewModel.stopPolling()
            }
        }
    }
    val visible = active && resumed && viewModel.current()
    val state = if (visible) viewModel.uiState.collectAsState().value else DadaUiState()
    val showing = visible && !state.hasDialog && !state.processing
    if (showing) KeepScreenOnBrightnessEffect()
    val visibleCode = state.qrContent.takeIf { showing }
    var image by remember(visibleCode, style) { mutableStateOf<DadaBitmap?>(null) }
    var failed by remember(visibleCode, style) { mutableStateOf(false) }
    LaunchedEffect(visibleCode, style) {
        val content = visibleCode ?: return@LaunchedEffect
        val rendered = withContext(Dispatchers.Default) { DadaRenderer.render(content, style) }
        if (!viewModel.current() || viewModel.uiState.value.qrContent != content) return@LaunchedEffect
        image = rendered
        failed = image == null
    }

    PageContent(
        insets = contentPadding,
        maxWidth = 440.dp,
        alignment = Alignment.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
        scrollUnderBottomBar = scrollUnderBottomBar,
    ) {
        DadaHint(if (state.miniProgram) "电机一卡通 · 请出示给商户扫码" else "校园卡付款码 · 请出示给商户扫码")
        Spacer(Modifier.height(20.dp))
        val current = image
        val error = if (failed) "二维码生成失败，请刷新" else state.error
        Box(Modifier.size(312.dp), contentAlignment = Alignment.Center) {
            val content: @Composable () -> Unit = {
                if (current != null) {
                    Image(current.bitmap.asImageBitmap(), "达达码二维码", Modifier.size(280.dp))
                } else if (error != null) {
                    Text(error, Modifier.resultEntrance(error), color = MiuixTheme.colorScheme.error)
                } else if (state.processing) {
                    LoadingHint("付款处理中，请勿重复扫码")
                } else if (showing) {
                    LoadingHint("正在准备付款码")
                }
            }
            if (style.transparent && current != null && !current.fallback) content()
            else AppCard(insideMargin = PaddingValues(16.dp)) { content() }
        }
        Spacer(Modifier.height(16.dp))
        val amount = state.balance?.let(::yuan) ?: "—"
        MetricText("校园卡余额  $amount", style = MiuixTheme.textStyles.title3)
        if (state.staleBalance) DadaHint(when {
            state.balance == null -> "余额暂不可用"
            state.cachedDate != null -> "上次记录 · " + state.cachedDate
            else -> "上次查询结果，余额更新失败"
        })
        Spacer(Modifier.height(8.dp))
        when {
            current != null -> DadaHint("${state.secondsLeft} 秒后自动刷新")
            state.error != null -> DadaHint("稍后自动重试")
        }
        if (current?.fallback == true) DadaHint("样式未通过识别检查，已切回黑白码")
        if (state.receiptUnavailable) LoadingHint("消费提醒暂不可用，正在重试")
        Spacer(Modifier.height(14.dp))
        Button(onClick = viewModel::refresh, enabled = showing && !state.loading) {
            BusyButtonText(state.loading, "刷新", "刷新中")
        }
        if (custom != null && custom.copy(receipts = true, image = "") != DadaStyle()) {
            Spacer(Modifier.height(8.dp))
            Button(onClick = { plain = !plain }) {
                Text(if (plain) "恢复自定义样式" else "临时使用黑白码")
            }
        }
    }
    if (visible && state.hasDialog) ReceiptDialog(state) { viewModel.dismissReceipt(state) }
}

@Composable
private fun DadaHint(text: String) {
    Text(text, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
}

private fun yuan(amount: Double) = "¥%.2f".format(Locale.ROOT, amount)

@Composable
private fun ReceiptDialog(state: DadaUiState, dismiss: () -> Unit) {
    val row = state.receipts.firstOrNull()
    val payment = state.payment
    Dialog(onDismissRequest = dismiss) {
        Card(modifier = Modifier.resultEntrance(), insideMargin = PaddingValues(24.dp)) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val title = when {
                    row != null -> "校园卡消费已入账"
                    payment == null -> "付款结果待确认"
                    payment.success -> "付款成功"
                    else -> "付款失败"
                }
                Text(title, style = MiuixTheme.textStyles.title3)
                (row?.amount ?: payment?.amount)?.let {
                    Text(yuan(it), style = MiuixTheme.textStyles.title1, color = MiuixTheme.colorScheme.primary)
                }
                when {
                    row != null -> {
                        if (row.peer.isNotBlank()) Text(row.peer, maxLines = 3)
                        DadaHint(row.date + "  " + row.time.chunked(2).joinToString(":"))
                        DadaHint("来自校园卡流水，可能包含实体卡消费")
                    }
                    payment == null -> DadaHint("请先核对校园卡流水，避免重复付款")
                    payment.success && payment.amount == null -> DadaHint("电机一卡通已确认，金额请查看校园卡流水")
                    else -> DadaHint("来自电机一卡通付款通知")
                }
                Button(onClick = dismiss, modifier = Modifier.fillMaxWidth()) { Text("知道了") }
            }
        }
    }
}
