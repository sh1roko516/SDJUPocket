package com.sh1roko.sdjupocket.ui.screen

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sh1roko.sdjupocket.ui.viewmodel.OverviewViewModel
import com.sh1roko.sdjupocket.ui.viewmodel.ScheduleViewModel
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.util.Locale

/**
 * 概览页（M6）：姓名/学号 + 今日课表 + 宿舍电量 + 校园卡，全部真实数据。
 * 刷新按钮并行刷新四块，任一失败只显示在该卡片里。
 */
@Composable
fun OverviewScreen(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
    onOpenSchedule: () -> Unit = {},
    onOpenElectricity: () -> Unit = {},
    onOpenCard: () -> Unit = {},
    viewModel: OverviewViewModel = viewModel(),
) {
    val state by viewModel.uiState.collectAsState()

    LaunchedEffect(Unit) {
        viewModel.onScreenShown()
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Spacer(modifier = Modifier.height(contentPadding.calculateTopPadding()))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Text(
                    text = if (state.userName.isEmpty()) "同学你好" else "你好，" + state.userName,
                    style = MiuixTheme.textStyles.title2,
                    color = MiuixTheme.colorScheme.onBackground,
                )
                Text(
                    text = state.loginName,
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
            Button(
                onClick = { viewModel.refresh() },
                enabled = !state.loading,
            ) {
                Text(if (state.loading) "刷新中" else "刷新")
            }
        }

        state.error?.let { error ->
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = error,
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.error,
            )
        }

        Spacer(modifier = Modifier.height(18.dp))

        // 今日课表
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onOpenSchedule),
            insideMargin = PaddingValues(16.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "今日课表",
                    style = MiuixTheme.textStyles.title4,
                    color = MiuixTheme.colorScheme.onSurface,
                )
                Text(
                    text = "查看全部 ›",
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = state.todayTitle,
                style = MiuixTheme.textStyles.title3,
                color = MiuixTheme.colorScheme.onSurface,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = state.todayDetail,
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            if (state.scheduleFromCache && state.scheduleUpdatedAt > 0L) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "离线数据 · 更新于 " + ScheduleViewModel.formatUpdatedAt(state.scheduleUpdatedAt),
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
            state.scheduleError?.let { scheduleError ->
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = scheduleError,
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.error,
                )
            }
            if (state.todayCourses.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                state.todayCourses.forEach { course ->
                    Text(
                        text = course.startTime + "  " + course.name +
                            (if (course.place.isNotBlank()) "  " + course.place.split(" ").last() else ""),
                        style = MiuixTheme.textStyles.footnote2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // 宿舍电量（真实数据；无房间号时引导填写）
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onOpenElectricity),
            insideMargin = PaddingValues(16.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "宿舍电量",
                    style = MiuixTheme.textStyles.title4,
                    color = MiuixTheme.colorScheme.onSurface,
                )
                Text(
                    text = "查看 ›",
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            when {
                state.roomNo.isBlank() -> {
                    Text(
                        text = "点击填写宿舍房间号",
                        style = MiuixTheme.textStyles.title3,
                        color = MiuixTheme.colorScheme.primary,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "填好后这里显示剩余电量与可用天数",
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }

                state.electricityAvailable -> {
                    Text(
                        text = format1(state.remainingKwh) + " 度",
                        style = MiuixTheme.textStyles.title2,
                        color = MiuixTheme.colorScheme.onSurface,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = state.estimatedDays?.let { "按 7 天用量还能用 " + format1(it) + " 天" }
                            ?: "数据不足，无法估算可用天数",
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }

                else -> {
                    Text(
                        text = if (state.loading) "正在读取…" else "暂无用电数据",
                        style = MiuixTheme.textStyles.title3,
                        color = MiuixTheme.colorScheme.onSurface,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = if (state.loading) {
                            "先读本地缓存，同时向 电机一卡通 刷新"
                        } else {
                            state.electricityError ?: "点「查看」或刷新重试"
                        },
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
            }
            if (state.roomNo.isNotBlank()) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "房间号 " + state.roomNo,
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // 校园卡（真实数据）
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onOpenCard),
            insideMargin = PaddingValues(16.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "校园卡",
                    style = MiuixTheme.textStyles.title4,
                    color = MiuixTheme.colorScheme.onSurface,
                )
                Text(
                    text = "查看 ›",
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            if (state.cardAvailable) {
                Text(
                    text = "¥" + format2(state.cardBalance),
                    style = MiuixTheme.textStyles.title2,
                    color = MiuixTheme.colorScheme.onSurface,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "今日消费 ¥" + format2(state.todaySpend),
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
                Text(
                    text = "基于本地流水，可能不完整",
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            } else {
                Text(
                    text = state.cardError ?: "暂无校园卡数据",
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = "数据来源：统一认证 / 教务 / 校园卡 epay（经 aTrust），点击刷新更新",
            style = MiuixTheme.textStyles.footnote2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        Spacer(modifier = Modifier.height(16.dp))
        Spacer(modifier = Modifier.height(contentPadding.calculateBottomPadding()))
    }
}

private fun format1(value: Double): String = String.format(Locale.ROOT, "%.1f", value)

private fun format2(value: Double): String = String.format(Locale.ROOT, "%.2f", value)
