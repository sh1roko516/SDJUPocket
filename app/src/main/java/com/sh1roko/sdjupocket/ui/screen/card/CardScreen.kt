package com.sh1roko.sdjupocket.ui.screen.card

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sh1roko.sdjupocket.data.model.CardTx
import com.sh1roko.sdjupocket.data.repository.CardDay
import com.sh1roko.sdjupocket.data.repository.CardRange
import com.sh1roko.sdjupocket.data.repository.CardRepository
import com.sh1roko.sdjupocket.data.repository.groupByDay
import com.sh1roko.sdjupocket.data.repository.isSpend
import com.sh1roko.sdjupocket.ui.component.AnimatedReading
import com.sh1roko.sdjupocket.ui.component.AppCard
import com.sh1roko.sdjupocket.ui.component.FeatureCardHeader
import com.sh1roko.sdjupocket.ui.component.InkScaffold
import com.sh1roko.sdjupocket.ui.component.InkScrollPane
import com.sh1roko.sdjupocket.ui.component.LoadingHint
import com.sh1roko.sdjupocket.ui.component.PageContent
import com.sh1roko.sdjupocket.ui.component.QueryStatusCard
import com.sh1roko.sdjupocket.ui.component.RefreshAction
import com.sh1roko.sdjupocket.ui.component.SegmentedTextSwitch
import com.sh1roko.sdjupocket.ui.component.SettingsReveal
import com.sh1roko.sdjupocket.ui.component.TopBarAction
import com.sh1roko.sdjupocket.ui.component.cardControlSurface
import com.sh1roko.sdjupocket.ui.component.charts.ChartPoint
import com.sh1roko.sdjupocket.ui.component.charts.HBarChart
import com.sh1roko.sdjupocket.ui.component.pageWidth
import com.sh1roko.sdjupocket.ui.component.resultEntrance
import com.sh1roko.sdjupocket.ui.viewmodel.CardUiState
import com.sh1roko.sdjupocket.ui.viewmodel.CardViewModel
import com.sh1roko.sdjupocket.ui.viewmodel.SamplePreview
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.flow.first
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.BankCards
import top.yukonga.miuix.kmp.icon.extended.GridView
import top.yukonga.miuix.kmp.icon.extended.Recent
import top.yukonga.miuix.kmp.icon.extended.Store
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 校园卡页（M4）：
 * - 余额卡 + 更新时间
 * - 本周 / 本月 / 本年 / 累计 四个数字（按本机保存的全部流水聚合）
 * - 常消费商户 Top N 横向条形图（Canvas）
 * - 交易流水：按本周 / 上周 / 本月 / 上月 / 全部切换；「全部」滚到底部自动继续加载
 * 流水全部保存在本机，更早的由仓库在后台补全。数据源未接入时显示空态（不崩溃），debug 下可预览示例数据。
 */
@Composable
fun CardScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: CardViewModel = viewModel(),
    active: Boolean = true,
) {
    var preview by remember { mutableStateOf<CardUiState?>(null) }
    // Only the live, resumed page subscribes to database backfill updates.
    val state = preview ?: if (active) {
        viewModel.uiState.collectAsStateWithLifecycle(minActiveState = Lifecycle.State.RESUMED).value
    } else remember(viewModel) { viewModel.uiState.value }
    val data = state.data
    val transactions = state.transactions
    val days = remember(transactions.rows) { transactions.rows.groupByDay() }
    val list = rememberLazyListState()
    val moreKey = "more:${state.range.name}:${transactions.rows.size}"
    if (active && preview == null && state.canLoadMore) {
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        LaunchedEffect(viewModel, lifecycle, moreKey) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                // A previous layout can still contain the old footer just after appending a page.
                snapshotFlow { list.layoutInfo.visibleItemsInfo.any { it.key == moreKey } }.first { it }
                viewModel.loadMore()
            }
        }
    }

    InkScaffold(
        title = if (preview != null) "示例预览" else "校园卡",
        onBack = onBack,
        modifier = modifier,
        actions = {
            if (preview != null) TopBarAction("退出预览") { preview = null }
            else RefreshAction(refreshing = state.refreshing || state.loading) { viewModel.load(true) }
        },
    ) { innerPadding ->
        if (!data.available) {
            PageContent(insets = innerPadding) {
                QueryStatusCard(
                    subject = "校园卡", loading = state.loading,
                    message = state.error ?: data.message,
                    onRetry = { viewModel.load(true) },
                ) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Button(onClick = { preview = SamplePreview.card(CardRange.ThisWeek) }) {
                        Text("预览示例数据（不保存）")
                    }
                }
            }
            return@InkScaffold
        }

        InkScrollPane(innerPadding, Modifier.pageWidth()) { padding ->
            LazyColumn(
                state = list,
                contentPadding = PaddingValues(
                    start = 16.dp, end = 16.dp, top = padding.calculateTopPadding() + 12.dp,
                    bottom = padding.calculateBottomPadding() + 28.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item("balance") {
                    BalanceCard(data, state.error)
                }
                item("statistics") {
                    StatisticsCard(state, preview != null)
                }
                item("merchants") {
                    MerchantsCard(data)
                }
                item("range") {
                    TransactionControls(state, retry = viewModel::retryTransactions) { range ->
                        if (preview == null) viewModel.setRange(range) else preview = SamplePreview.card(range)
                    }
                }
                items(days, key = { "day:${it.date}" }, contentType = { "day" }) { day ->
                    DayCard(day, partial = transactions.hasMore && day === days.last())
                }
                if (transactions.rows.isNotEmpty() && state.transactionError) {
                    item("retry") {
                        Text("读取交易流水失败", color = MiuixTheme.colorScheme.error)
                        TopBarAction("重试", onClick = viewModel::retryTransactions)
                    }
                } else if (transactions.hasMore && !state.transactionError) {
                    item(moreKey) {
                        val left = transactions.total - transactions.rows.size
                        TopBarAction(
                            if (state.readingTransactions) "正在读取流水…" else "加载更多（还有 $left 笔）",
                            enabled = state.canLoadMore, busy = state.readingTransactions, onClick = viewModel::loadMore,
                        )
                    }
                }
                item("source") {
                    SettingsReveal(state.backfilling) {
                        LoadingHint("正在补全更早的流水")
                        Spacer(modifier = Modifier.height(6.dp))
                    }
                    Text(
                        text = "数据源：校园一卡通 epay（经 aTrust 零信任网关访问）",
                        style = MiuixTheme.textStyles.footnote2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
            }
        }
    }
}

@Composable
private fun BalanceCard(data: CardRepository.CardData, error: String?) {
    error?.let {
        Text(
            text = it,
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.error,
        )
        Spacer(modifier = Modifier.height(8.dp))
    }
    data.message?.let { message ->
        Text(
            text = message,
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.error,
        )
        Spacer(modifier = Modifier.height(8.dp))
    }
    AppCard(modifier = Modifier.fillMaxWidth().resultEntrance(), insideMargin = PaddingValues(18.dp)) {
        FeatureCardHeader("校园卡余额", MiuixIcons.BankCards)
        Spacer(modifier = Modifier.height(12.dp))
        AnimatedReading(data.balance?.let { "¥" + formatMoney(it) } ?: "暂无余额数据") {
            Text(it, style = MiuixTheme.textStyles.title1, color = MiuixTheme.colorScheme.onSurface)
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = if (data.updatedAt.isBlank()) "尚未更新" else "更新于 " + data.updatedAt,
            style = MiuixTheme.textStyles.footnote2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
    }
}

@Composable
private fun StatisticsCard(state: CardUiState, preview: Boolean) {
    val data = state.data
    AppCard(modifier = Modifier.fillMaxWidth(), insideMargin = PaddingValues(16.dp)) {
        FeatureCardHeader("消费统计", MiuixIcons.GridView)
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = buildString {
                append(if (!preview) "统计基于本机保存的流水" else "示例流水仅供预览，不会保存")
                if (!preview && data.transactionCount > 0) {
                    append("：已保存 " + data.transactionCount + " 笔，最早 " + data.earliestTransaction.take(10))
                }
                append("。")
                if (state.backfilling) append("正在补全历史，金额可能偏小。")
                else if (!state.historyComplete) append("历史流水尚未补全，点右上角刷新可重试。")
            },
            style = MiuixTheme.textStyles.footnote2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        Spacer(modifier = Modifier.height(10.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatCell(Modifier.weight(1f), "本周", data.weekSpend)
            StatCell(Modifier.weight(1f), "本月", data.monthSpend)
        }
        Spacer(modifier = Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatCell(Modifier.weight(1f), "本年", data.yearSpend)
            StatCell(Modifier.weight(1f), "累计", data.totalSpend)
        }
    }
}

@Composable
private fun MerchantsCard(data: CardRepository.CardData) {
    AppCard(modifier = Modifier.fillMaxWidth(), insideMargin = PaddingValues(16.dp)) {
        FeatureCardHeader("常消费商户", MiuixIcons.Store)
        Spacer(modifier = Modifier.height(10.dp))
        if (data.topMerchants.isEmpty()) {
            Text(
                text = "暂无消费记录",
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        } else {
            HBarChart(
                items = remember(data.topMerchants) {
                    data.topMerchants.map { ChartPoint(it.merchant, it.amount.toFloat()) }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height((data.topMerchants.size * 40).dp.coerceAtLeast(80.dp)),
            )
        }
    }
}

@Composable
private fun TransactionControls(
    state: CardUiState,
    retry: () -> Unit,
    select: (CardRange) -> Unit,
) {
    val transactions = state.transactions
    AppCard(
        modifier = Modifier.fillMaxWidth().animateContentSize(tween(220)),
        insideMargin = PaddingValues(16.dp),
    ) {
        FeatureCardHeader("交易流水", MiuixIcons.Recent)
        Spacer(modifier = Modifier.height(8.dp))
        // 五个选项在窄屏上放不下，这一行可以横向滑动
        SegmentedTextSwitch(
            options = CardRange.entries.map { it.label },
            selectedIndex = state.range.ordinal,
            onSelect = { select(CardRange.entries[it]) },
        )
        Spacer(modifier = Modifier.height(10.dp))
        if (state.transactionError && transactions.rows.isEmpty()) {
            Text("读取交易流水失败", color = MiuixTheme.colorScheme.error)
            TopBarAction("重试", onClick = retry)
        }
        if (transactions.rows.isEmpty() && (state.readingTransactions || state.transactionError)) {
            if (state.readingTransactions) LoadingHint("正在读取流水", Modifier.padding(vertical = 12.dp))
            return@AppCard
        }
        Text(
            text = listOfNotNull(
                transactions.rangeTitle.takeIf { it.isNotBlank() },
                "支出 ¥" + formatMoney(transactions.totals.spend),
                ("充值 ¥" + formatMoney(transactions.totals.recharge)).takeIf { transactions.totals.recharge > 0 },
                transactions.total.toString() + " 笔",
            ).joinToString(" · "),
            modifier = Modifier.resultEntrance(state.range),
            style = MiuixTheme.textStyles.footnote2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        if (transactions.rows.isEmpty()) {
            Spacer(modifier = Modifier.height(8.dp))
            if (state.loading) LoadingHint("正在读取流水")
            else Text(
                text = if (state.range == CardRange.All) {
                    "还没有流水"
                } else {
                    "这段时间没有流水"
                },
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
    }
}

@Composable
private fun DayCard(day: CardDay, partial: Boolean) {
    AppCard(modifier = Modifier.fillMaxWidth(), insideMargin = PaddingValues(16.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = dayTitle(day.date),
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            Text(
                text = if (partial) {
                    "已显示支出 ¥" + formatMoney(day.spend)
                } else {
                    "支出 ¥" + formatMoney(day.spend)
                },
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
        day.rows.forEach { tx -> TransactionRow(tx) }
    }
}

/** 一笔流水：左边商户和时间，右边金额（消费为负、充值为正） */
@Composable
private fun TransactionRow(tx: CardTx) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = tx.merchant,
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = tx.time.substringAfter(' ', ""),
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
        Text(
            text = if (tx.isSpend()) {
                "-¥" + formatMoney(tx.amount)
            } else {
                "+¥" + formatMoney(kotlin.math.abs(tx.amount))
            },
            style = MiuixTheme.textStyles.footnote1,
            color = if (tx.isSpend()) MiuixTheme.colorScheme.onSurface else MiuixTheme.colorScheme.primary,
        )
    }
}

@Composable
private fun StatCell(modifier: Modifier = Modifier, label: String, amount: Double) {
    Column(
        modifier = modifier.cardControlSurface().padding(12.dp),
        horizontalAlignment = Alignment.Start,
    ) {
        Text(
            text = label,
            style = MiuixTheme.textStyles.footnote2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = "¥" + formatMoney(amount),
            style = MiuixTheme.textStyles.title3,
            color = MiuixTheme.colorScheme.onSurface,
        )
    }
}

private val DAY_TITLE = DateTimeFormatter.ofPattern("M月d日 E", Locale.CHINA)

/** 「2026-12-04」->「12月4日 星期五」 */
private fun dayTitle(date: String): String =
    runCatching { LocalDate.parse(date).format(DAY_TITLE) }.getOrDefault(date)

private fun formatMoney(value: Double): String = String.format(Locale.ROOT, "%.2f", value)
