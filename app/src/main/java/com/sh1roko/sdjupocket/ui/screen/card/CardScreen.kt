package com.sh1roko.sdjupocket.ui.screen.card

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sh1roko.sdjupocket.BuildConfig
import com.sh1roko.sdjupocket.ui.component.BackAction
import com.sh1roko.sdjupocket.ui.component.FeatureAccent
import com.sh1roko.sdjupocket.ui.component.FeatureCardHeader
import com.sh1roko.sdjupocket.ui.component.RefreshAction
import com.sh1roko.sdjupocket.ui.component.charts.ChartPoint
import com.sh1roko.sdjupocket.ui.component.charts.HBarChart
import com.sh1roko.sdjupocket.ui.viewmodel.CardViewModel
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Card
import com.sh1roko.sdjupocket.ui.component.PageContent
import com.sh1roko.sdjupocket.ui.theme.pageBackgroundColor
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.BankCards
import top.yukonga.miuix.kmp.icon.extended.GridView
import top.yukonga.miuix.kmp.icon.extended.Recent
import top.yukonga.miuix.kmp.icon.extended.Store
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.util.Locale

/**
 * 校园卡页（M4）：
 * - 余额卡 + 更新时间
 * - 本周 / 本月 / 本年 / 累计 四个数字（本地流水聚合）
 * - 常消费商户 Top N 横向条形图（Canvas）
 * 数据源未接入时显示空态（不崩溃），debug 下可注入示例数据。
 */
@Composable
fun CardScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: CardViewModel = viewModel(),
) {
    val state by viewModel.uiState.collectAsState()
    val data = state.data

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = pageBackgroundColor(),
        topBar = {
            SmallTopAppBar(
                title = "校园卡",
                color = pageBackgroundColor(),
                navigationIcon = { BackAction(onBack) },
                actions = {
                    RefreshAction(refreshing = state.refreshing || state.loading) { viewModel.load(true) }
                },
            )
        },
    ) { innerPadding ->
        PageContent(insets = innerPadding) {
            state.error?.let { error ->
                Text(
                    text = error,
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.error,
                )
                Spacer(modifier = Modifier.height(8.dp))
            }

            if (!data.available) {
                // debug 入口：连点「数据接入中」卡片 5 次才解锁（避免误触污染真实数据）
                var debugTapCount by remember { mutableStateOf(0) }
                var debugUnlocked by remember { mutableStateOf(false) }
                EmptyCard(
                    message = data.message ?: "接口尚未打通，接入后自动展示",
                    modifier = Modifier.clickable {
                        if (!debugUnlocked) {
                            debugTapCount++
                            if (debugTapCount >= 5) debugUnlocked = true
                        }
                    },
                )
                if (BuildConfig.DEBUG && debugUnlocked) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Button(onClick = { viewModel.seedSampleData() }) {
                        Text("填入示例数据（调试）")
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "仅 debug 包可见；用于验证聚合与图表",
                        style = MiuixTheme.textStyles.footnote2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
                return@PageContent
            }

            // 余额卡
            data.message?.let { message ->
                Text(
                    text = message,
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.error,
                )
                Spacer(modifier = Modifier.height(8.dp))
            }
            Card(modifier = Modifier.fillMaxWidth(), insideMargin = PaddingValues(18.dp)) {
                FeatureCardHeader("校园卡余额", MiuixIcons.BankCards, FeatureAccent.Wallet)
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "¥" + formatMoney(data.balance),
                    style = MiuixTheme.textStyles.title1,
                    color = MiuixTheme.colorScheme.onSurface,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = if (data.updatedAt.isBlank()) "尚未更新" else "更新于 " + data.updatedAt,
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            // 四个消费数字
            Card(modifier = Modifier.fillMaxWidth(), insideMargin = PaddingValues(16.dp)) {
                FeatureCardHeader("消费统计", MiuixIcons.GridView, FeatureAccent.Wallet)
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "统计基于本机保存的流水，每次更新最多获取最近 40 笔，金额可能不完整",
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

            Spacer(modifier = Modifier.height(12.dp))

            // 常消费商户
            Card(modifier = Modifier.fillMaxWidth(), insideMargin = PaddingValues(16.dp)) {
                FeatureCardHeader("常消费商户", MiuixIcons.Store, FeatureAccent.Wallet)
                Spacer(modifier = Modifier.height(10.dp))
                if (data.topMerchants.isEmpty()) {
                    Text(
                        text = "暂无消费记录",
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                } else {
                    HBarChart(
                        items = data.topMerchants.map {
                            ChartPoint(it.merchant, it.amount.toFloat())
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height((data.topMerchants.size * 40).dp.coerceAtLeast(80.dp)),
                    )
                }
            }

            if (data.recentTransactions.isNotEmpty()) {
                Spacer(modifier = Modifier.height(12.dp))
                Card(modifier = Modifier.fillMaxWidth(), insideMargin = PaddingValues(16.dp)) {
                    FeatureCardHeader("最近流水", MiuixIcons.Recent, FeatureAccent.Wallet)
                    Spacer(modifier = Modifier.height(10.dp))
                    data.recentTransactions.forEach { tx ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = tx.merchant,
                                    style = MiuixTheme.textStyles.footnote1,
                                    color = MiuixTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                )
                                Text(
                                    text = tx.time,
                                    style = MiuixTheme.textStyles.footnote2,
                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                )
                            }
                            Text(
                                text = if (tx.type == "充值") {
                                    "+¥" + formatMoney(java.lang.Math.abs(tx.amount))
                                } else {
                                    "-¥" + formatMoney(tx.amount)
                                },
                                style = MiuixTheme.textStyles.footnote1,
                                color = if (tx.type == "充值") MiuixTheme.colorScheme.primary
                                else MiuixTheme.colorScheme.onSurface,
                            )
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = "数据源：校园一卡通 epay（经 aTrust 零信任网关访问）",
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun StatCell(modifier: Modifier = Modifier, label: String, amount: Double) {
    Column(
        modifier = modifier.background(MiuixTheme.colorScheme.surface, RoundedCornerShape(12.dp)).padding(12.dp),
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

@Composable
private fun EmptyCard(message: String, modifier: Modifier = Modifier) {
    Card(modifier = modifier.fillMaxWidth(), insideMargin = PaddingValues(20.dp)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = "数据接入中",
                style = MiuixTheme.textStyles.title3,
                color = MiuixTheme.colorScheme.onSurface,
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = message,
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
    }
}

private fun formatMoney(value: Double): String = String.format(Locale.ROOT, "%.2f", value)
