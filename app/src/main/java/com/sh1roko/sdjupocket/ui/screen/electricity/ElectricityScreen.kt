package com.sh1roko.sdjupocket.ui.screen.electricity

import androidx.compose.foundation.clickable
import androidx.compose.foundation.Image
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import android.content.Intent
import android.widget.Toast
import com.sh1roko.sdjupocket.BuildConfig
import com.sh1roko.sdjupocket.data.local.ElecTokenStore
import com.sh1roko.sdjupocket.data.repository.ElectricityRepository
import com.sh1roko.sdjupocket.data.runtime.RuntimeApkImporter
import com.sh1roko.sdjupocket.ui.component.AnimatedDetailPage
import com.sh1roko.sdjupocket.ui.component.FeatureCardHeader
import com.sh1roko.sdjupocket.ui.component.InkScaffold
import com.sh1roko.sdjupocket.ui.component.RefreshAction
import com.sh1roko.sdjupocket.ui.component.TopBarAction
import com.sh1roko.sdjupocket.ui.component.SegmentedTextSwitch
import com.sh1roko.sdjupocket.ui.component.charts.BarChart
import com.sh1roko.sdjupocket.ui.component.charts.CalendarHeatmap
import com.sh1roko.sdjupocket.ui.component.charts.ChartPoint
import com.sh1roko.sdjupocket.ui.component.charts.LineChart
import com.sh1roko.sdjupocket.data.repository.BarRange
import com.sh1roko.sdjupocket.data.repository.BalanceRange
import com.sh1roko.sdjupocket.ui.viewmodel.ElectricityUiState
import com.sh1roko.sdjupocket.ui.viewmodel.ElectricityViewModel
import com.sh1roko.sdjupocket.ui.viewmodel.ElectricityLoginViewModel
import top.yukonga.miuix.kmp.basic.Button
import com.sh1roko.sdjupocket.ui.component.AppCard
import com.sh1roko.sdjupocket.ui.component.PageContent
import com.sh1roko.sdjupocket.ui.theme.ElectricityIcon
import com.sh1roko.sdjupocket.ui.theme.TabScheduleIcon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.BankCards
import top.yukonga.miuix.kmp.icon.extended.ListView
import top.yukonga.miuix.kmp.icon.extended.Location
import top.yukonga.miuix.kmp.icon.extended.Recent
import top.yukonga.miuix.kmp.icon.extended.Scan
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.util.Locale
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay

/**
 * 宿舍用电页（M4）：
 * - 顶部两卡：剩余电量 + 还能用几天 / 昨日用电 + 约多少钱
 * - 趋势图：日 / 周 / 月，可以一段一段往前翻看更早的数据
 * - 日历热力图：每天的用电量，可以往前翻月
 * - 余额折线：7 天 ~ 1 年、全部历史
 * 本地保存 2026-09-01 起的用电记录；近期之外的月份在拿到令牌后后台补全。
 * 数据源未接入时显示空态（不崩溃），debug 下可注入示例数据验证图表。
 */
@Composable
fun ElectricityScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = true,
    viewModel: ElectricityViewModel = viewModel(),
    loginViewModel: ElectricityLoginViewModel = viewModel(),
) {
    val state by viewModel.uiState.collectAsState()
    val data = state.data
    val context = LocalContext.current
    val login by loginViewModel.state.collectAsState()
    var configuring by rememberSaveable { mutableStateOf(false) }
    val readingsScroll = rememberScrollState()
    val configScroll = rememberScrollState()
    val configuringActive = active && configuring
    DisposableEffect(configuringActive) {
        onDispose { if (configuringActive) loginViewModel.cancel() }
    }
    LaunchedEffect(login.connected) {
        if (login.connected) {
            configuring = false
            viewModel.load(true)
        }
    }
    var remainingSeconds by remember { mutableStateOf(0L) }
    LaunchedEffect(login.expiresAt) {
        while (login.expiresAt > 0) {
            remainingSeconds = ((login.expiresAt - System.currentTimeMillis()) / 1000).coerceAtLeast(0)
            if (remainingSeconds == 0L) break
            delay(1000)
        }
    }
    val scope = rememberCoroutineScope()
    var importing by remember { mutableStateOf(false) }
    var importMessage by remember { mutableStateOf<String?>(null) }
    val importer = remember(context) { RuntimeApkImporter(context) }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            importing = true
            importMessage = null
            scope.launch {
                importMessage = when (importer.import(uri)) {
                    RuntimeApkImporter.Result.READY -> "已导入运行时，尚未验证登录"
                    RuntimeApkImporter.Result.UNSUPPORTED_DEVICE -> "当前设备暂不支持此运行时"
                    RuntimeApkImporter.Result.INVALID_FILE -> "无法读取安装包，请重新选择"
                    RuntimeApkImporter.Result.FILE_TOO_LARGE -> "安装包过大，请重新选择"
                    RuntimeApkImporter.Result.UNRECOGNIZED_PACKAGE -> "未识别的安装包，请检查版本和文件完整性"
                    RuntimeApkImporter.Result.HOST_RESTRICTED_202 -> "WeAppDev 2.0.2 不支持口袋电机作为宿主，已保留原配置"
                    RuntimeApkImporter.Result.UNSUPPORTED_HOST -> "此版本暂不支持在口袋电机内登录"
                    RuntimeApkImporter.Result.IO_ERROR -> "读取安装包失败，请检查存储空间并重试"
                }
                importing = false
            }
        }
    }

    // 房间号输入框：必须保留 selection，否则光标每次回到 0（M1 踩过的坑）
    var roomField by remember { mutableStateOf(TextFieldValue(state.roomNoDraft)) }
    LaunchedEffect(state.roomNo) {
        if (roomField.text != state.roomNo) roomField = TextFieldValue(state.roomNo)
    }
    // 进入页面时刷新「模块心跳/令牌」状态（心跳可能在上次离开后已过期）
    LaunchedEffect(Unit) { viewModel.syncModuleState() }

    AnimatedDetailPage(
        target = configuring,
        isDetail = { it },
        label = "electricity settings",
        previousPage = { false },
        predictiveBackEnabled = active,
        onBack = { configuring = false },
        modifier = modifier,
    ) { showingConfig ->
        InkScaffold(
            title = if (showingConfig) "用电配置" else "宿舍用电",
            onBack = { if (showingConfig) configuring = false else onBack() },
            actions = {
                if (!showingConfig) {
                    RefreshAction(refreshing = state.refreshing || state.loading) { viewModel.load(true) }
                    TopBarAction("配置") { configuring = true }
                }
            },
        ) { innerPadding ->
            PageContent(insets = innerPadding, scrollState = if (showingConfig) configScroll else readingsScroll) {
                state.error?.let { error ->
                    Text(
                        text = error,
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.error,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                }

                if (showingConfig) {
                    SectionCard {
                        FeatureCardHeader("宿舍房间号", MiuixIcons.Location)
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "请输入 6 位房间号，例如 131602。",
                            style = MiuixTheme.textStyles.footnote2,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextField(
                                value = roomField,
                                onValueChange = { value ->
                                    roomField = value
                                    viewModel.onRoomNoChange(value.text)
                                },
                                modifier = Modifier.fillMaxWidth(),
                                label = "如 131602",
                                useLabelAsPlaceholder = true,
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            )
                            Button(
                                onClick = { if (viewModel.saveRoomNo()) configuring = false },
                                enabled = !login.busy && !importing,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("保存并查询")
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))

                    SectionCard {
                        FeatureCardHeader("微信登录", MiuixIcons.Scan)
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            "1.1.0 测试版可从 APK 导入，但上游更新后扫码可能失败。2.0.2 暂不支持导入。",
                            style = MiuixTheme.textStyles.footnote2,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Button(onClick = { filePicker.launch(arrayOf("application/vnd.android.package-archive", "application/octet-stream")) }, enabled = !importing && !login.busy) {
                            Text(if (importing) "正在检查…" else "选择安装包")
                        }
                        importMessage?.let {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(it, style = MiuixTheme.textStyles.footnote2)
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        Button(onClick = { loginViewModel.start() }, enabled = !login.busy && !importing) {
                            Text("微信扫码登录")
                        }
                        login.qr?.let { bitmap ->
                            Spacer(modifier = Modifier.height(10.dp))
                            Image(bitmap.asImageBitmap(), contentDescription = "微信登录二维码", modifier = Modifier.fillMaxWidth().height(220.dp))
                            Text("二维码剩余 ${remainingSeconds} 秒", style = MiuixTheme.textStyles.footnote2)
                        }
                        if (login.message.isNotBlank()) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(login.message, style = MiuixTheme.textStyles.footnote2)
                        }
                        if (login.busy) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Button(onClick = { loginViewModel.cancel() }) { Text("取消登录") }
                        }
                        if (!login.busy) {
                            Spacer(modifier = Modifier.height(10.dp))
                            Button(onClick = { loginViewModel.clearLogin(false) }) { Text("退出用电登录") }
                            Spacer(modifier = Modifier.height(8.dp))
                            Button(onClick = { loginViewModel.clearLogin(true) }) { Text("移除运行时") }
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))

                    // LSPosed 模块 / 电机一卡通 令牌状态（M9b）
                    ModuleStatusCard(
                        state = state,
                        onOpenWeixin = { openWeixinElectricity(context) },
                    )
                    return@PageContent
                }

                // 房间号为空：只给引导，不发起查询、不报错
                if (state.roomNo.isBlank()) {
                    SectionCard {
                        Text(
                            text = "还没有填写宿舍房间号",
                            style = MiuixTheme.textStyles.title3,
                            color = MiuixTheme.colorScheme.onSurface,
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "配置房间号后即可查询宿舍用电。",
                            style = MiuixTheme.textStyles.footnote1,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Button(onClick = { configuring = true }) { Text("配置房间号") }
                    }
                    return@PageContent
                }

                if (!data.available) {
                    // debug 入口：连点「数据接入中」卡片 5 次才解锁（避免误触污染真实数据）
                    var debugTapCount by remember { mutableStateOf(0) }
                    var debugUnlocked by remember { mutableStateOf(false) }
                    EmptyCard(
                        message = if (state.loading && !data.available) {
                            "正在读取用电数据…（优先读本地缓存）"
                        } else {
                            data.message ?: "接口尚未打通，接入后自动展示"
                        },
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
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "清空本地数据（调试）",
                            style = MiuixTheme.textStyles.footnote1,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            modifier = Modifier.clickable { viewModel.clearLocalData() },
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "仅 debug 包可见；用于验证图表与聚合逻辑",
                            style = MiuixTheme.textStyles.footnote2,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    }
                    // 三张图表保留空态（有房间号但接口没给电量时，页面结构不突变）
                    Spacer(modifier = Modifier.height(12.dp))
                    EmptyChartCard("用电趋势", MiuixIcons.ListView)
                    Spacer(modifier = Modifier.height(12.dp))
                    EmptyChartCard("每日用电", TabScheduleIcon)
                    Spacer(modifier = Modifier.height(12.dp))
                    EmptyChartCard("余额变化", MiuixIcons.BankCards)
                    return@PageContent
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    InfoCard(
                        modifier = Modifier.weight(1f),
                        label = "剩余电量",
                        icon = ElectricityIcon,
                        value = format1(data.remainingKwh) + " 度",
                        hint = data.estimatedDays?.let { "按历史用量预计还能用 " + format1(it) + " 天" }
                            ?: "数据不足，无法估算",
                    )
                    InfoCard(
                        modifier = Modifier.weight(1f),
                        label = "昨日用电",
                        icon = MiuixIcons.Recent,
                        value = data.yesterdayUsage?.let { format1(it) + " 度" } ?: "—",
                        hint = data.yesterdayCost?.let { "约 " + formatMoney(it) + "（" + format1(data.pricePerKwh) + " 元/度）" }
                            ?: "暂无昨日数据",
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                // 用电趋势（日/周/月）：本地保存了全部历史，可以一段一段往前翻
                SectionCard {
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Box(modifier = Modifier.weight(1f)) {
                            FeatureCardHeader("用电趋势", MiuixIcons.ListView)
                        }
                        TopBarAction("更早", enabled = state.trend.canGoEarlier) { viewModel.showEarlierBars() }
                        TopBarAction("较近", enabled = state.barOffset > 0) { viewModel.showLaterBars() }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    SegmentedTextSwitch(
                        options = BarRange.entries.map { it.label },
                        selectedIndex = BarRange.entries.indexOf(state.barRange),
                        onSelect = { index -> viewModel.setBarRange(BarRange.entries[index]) },
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = state.trend.title,
                        style = MiuixTheme.textStyles.footnote2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    if (state.trend.points.isEmpty()) {
                        Text(
                            text = "这段时间暂无用电数据",
                            style = MiuixTheme.textStyles.footnote1,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    } else {
                        BarChart(
                            points = state.trend.points.map {
                                ChartPoint(it.label, it.value, partial = it.partial, detail = it.detail)
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(150.dp),
                            valueSuffix = " 度",
                        )
                        Text(
                            text = if (state.trend.points.any { it.partial }) {
                                "点击柱子查看该时段用电量；颜色较浅的柱子表示该时段缺部分数据"
                            } else {
                                "点击柱子查看该时段用电量"
                            },
                            style = MiuixTheme.textStyles.footnote2,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // 日历热力图，可以往前翻月
                SectionCard {
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Box(modifier = Modifier.weight(1f)) {
                            FeatureCardHeader("每日用电", TabScheduleIcon)
                        }
                        TopBarAction("上月", enabled = state.heatmap.canGoEarlier) { viewModel.showEarlierMonth() }
                        TopBarAction("下月", enabled = state.heatmapOffset > 0) { viewModel.showLaterMonth() }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = state.heatmap.year.toString() + " 年 " + state.heatmap.month + " 月",
                        style = MiuixTheme.textStyles.footnote2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    CalendarHeatmap(
                        year = state.heatmap.year,
                        month = state.heatmap.month,
                        values = state.heatmap.values,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = if (state.heatmap.values.isEmpty()) "这个月暂无用电记录" else "颜色越深表示当天用电越多",
                        style = MiuixTheme.textStyles.footnote2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                // 余额折线
                SectionCard {
                    FeatureCardHeader("余额变化", MiuixIcons.BankCards)
                    Spacer(modifier = Modifier.height(8.dp))
                    // 选项比较多，窄屏下这一行可以横向滑动
                    SegmentedTextSwitch(
                        options = BalanceRange.entries.map { it.label },
                        selectedIndex = BalanceRange.entries.indexOf(state.balanceRange),
                        onSelect = { index -> viewModel.setBalanceRange(BalanceRange.entries[index]) },
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    if (state.balance.size < 2) {
                        Text(
                            text = "这段时间暂无余额记录",
                            style = MiuixTheme.textStyles.footnote1,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    } else {
                        LineChart(
                            values = state.balance.map { it.balance.toFloat() },
                            labels = state.balance.map { it.date },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(130.dp),
                        )
                    }
                    Text(
                        text = "点击或拖动曲线查看当天剩余电量",
                        style = MiuixTheme.textStyles.footnote2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }

                Spacer(modifier = Modifier.height(16.dp))
                if (state.backfilling) {
                    Text(
                        text = "正在补全更早的用电记录…",
                        style = MiuixTheme.textStyles.footnote2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                }
                Text(
                    text = "数据更新于 " + data.updatedAt + " · 房间 " + data.roomId,
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
                if (data.earliestDate.isNotBlank()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "已保存 " + data.usageByDate.size + " 天用电记录，最早到 " + data.earliestDate,
                        style = MiuixTheme.textStyles.footnote2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = when (state.source) {
                        ElectricityRepository.Source.ELEC_API -> "数据源：电费服务"
                        ElectricityRepository.Source.EPAY -> "数据源：校园一卡通 epay（备用）"
                        else -> "数据源：本地缓存（打开电机一卡通电费页可刷新实时数据）"
                    },
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun InfoCard(
    modifier: Modifier = Modifier,
    label: String,
    icon: ImageVector,
    value: String,
    hint: String,
) {
    AppCard(modifier = modifier, insideMargin = PaddingValues(14.dp)) {
        FeatureCardHeader(label, icon)
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = value,
            style = MiuixTheme.textStyles.title2,
            color = MiuixTheme.colorScheme.onSurface,
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = hint,
            style = MiuixTheme.textStyles.footnote2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
    }
}

@Composable
private fun SectionCard(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    AppCard(modifier = Modifier.fillMaxWidth(), insideMargin = PaddingValues(14.dp)) {
        content()
    }
}

/**
 * 模块/令牌状态卡（M9b）：
 * - 电机一卡通 已接通 -> 显示已连接；
 * - 令牌过期 -> 引导打开 电机一卡通 刷新；
 * - 模块已激活但还没令牌 -> 等待微信小程序；
 * - 无模块 -> 提示启用 LSPosed 模块，同时保留微信跳转。
 */
@Composable
private fun ModuleStatusCard(
    state: ElectricityUiState,
    onOpenWeixin: () -> Unit,
) {
    val data = state.data
    val title: String
    val desc: String
    val actionLabel: String?
    when {
        data.available && state.source == ElectricityRepository.Source.ELEC_API -> {
            title = "用电服务已连接"
            desc = "当前显示电费服务的用电数据" + remainingTokenText(state.tokenExpiresInMillis) + "。"
            actionLabel = null
        }

        data.available && state.source == ElectricityRepository.Source.EPAY -> {
            title = "备用数据源：aTrust / epay 电费"
            desc = "当前显示 epay 电费数据。"
            actionLabel = "在微信中查看"
        }

        state.tokenStatus == ElecTokenStore.TokenStatus.VALID -> {
            title = "电费令牌有效" + remainingTokenText(state.tokenExpiresInMillis)
            val cacheNote = if (data.updatedAt.isNotBlank()) "（本地缓存更新于 " + data.updatedAt + "）" else ""
            desc = state.elecError
                ?.let { it + cacheNote }
                ?: "正在用 电机一卡通 令牌查询用电数据…（若长时间无数据，请检查房间号或点右上角刷新）"
            actionLabel = null
        }

        state.tokenStatus == ElecTokenStore.TokenStatus.EXPIRED -> {
            title = "电费令牌已过期"
            desc = if (state.moduleActive) "请在微信中打开「电机一卡通」刷新授权。"
                else "暂时无法自动续期，可先在微信中查看。"
            actionLabel = "在微信中查看"
        }

        state.moduleActive -> {
            title = "LSPosed 模块已激活"
            desc = "正在等待微信「电机一卡通」登录令牌：在微信打开 电机一卡通 小程序即可自动同步。"
            actionLabel = "打开 电机一卡通"
        }

        else -> {
            title = "尚未登录用电服务"
            desc = "可以在上方导入兼容的运行时并扫码登录，也可以直接在微信中查看。"
            actionLabel = "在微信中查看"
        }
    }
    SectionCard {
        Text(
            text = title,
            style = MiuixTheme.textStyles.title4,
            color = MiuixTheme.colorScheme.onSurface,
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = desc,
            style = MiuixTheme.textStyles.footnote2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        if (actionLabel != null) {
            Spacer(modifier = Modifier.height(10.dp))
            Button(onClick = onOpenWeixin) {
                Text(actionLabel)
            }
        }
    }
}

/** 把剩余有效期格式化成「，剩余 1 小时 23 分钟」；未知返回空串 */
private fun remainingTokenText(remainingMillis: Long): String {
    if (remainingMillis <= 0L) return ""
    val minutes = remainingMillis / 60_000L
    return if (minutes >= 60L) {
        "，剩余 " + (minutes / 60L) + " 小时 " + (minutes % 60L) + " 分钟"
    } else {
        "，剩余 " + minutes + " 分钟"
    }
}

@Composable
private fun EmptyChartCard(title: String, icon: ImageVector) {
    SectionCard {
        FeatureCardHeader(title, icon)
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = "暂无数据",
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
    }
}

@Composable
private fun EmptyCard(message: String, modifier: Modifier = Modifier) {
    AppCard(modifier = modifier.fillMaxWidth(), insideMargin = PaddingValues(20.dp)) {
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

/**
 * 打开微信并引导用户进入「电机一卡通 → 卡务中心 → 电费缴纳」。
 *
 * 小程序 URL Scheme（weixin://dl/business/?appid=…）需要后端生成 t 参数，
 * 直接带 appid 会提示「当前页面无法访问」（真机实测），所以这里只唤起微信并给出路径提示；
 * 用户打开电费页后，LSPosed 模块会自动捕获新令牌，App 回来即可刷新。
 */
private fun openWeixinElectricity(context: android.content.Context) {
    val launchIntent = context.packageManager.getLaunchIntentForPackage("com.tencent.mm")
    launchIntent?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    val launched = launchIntent != null &&
        runCatching { context.startActivity(launchIntent) }.isSuccess
    Toast.makeText(
        context,
        if (launched) {
            "已打开微信：发现 → 小程序 → 电机一卡通 → 卡务中心 → 电费缴纳"
        } else {
            "未找到微信，请手动打开微信搜索「电机一卡通」小程序"
        },
        Toast.LENGTH_LONG,
    ).show()
}

private fun format1(value: Double): String = String.format(Locale.ROOT, "%.1f", value)

private fun formatMoney(value: Double): String = String.format(Locale.ROOT, "¥%.2f", value)
