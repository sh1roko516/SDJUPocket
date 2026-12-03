package com.sh1roko.sdjupocket.ui.screen.electricity

import androidx.compose.foundation.clickable
import androidx.compose.foundation.Image
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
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
import com.sh1roko.sdjupocket.ui.component.BackAction
import com.sh1roko.sdjupocket.ui.component.AnimatedDetailPage
import com.sh1roko.sdjupocket.ui.component.FeatureCardHeader
import com.sh1roko.sdjupocket.ui.component.RefreshAction
import com.sh1roko.sdjupocket.ui.component.TopBarAction
import com.sh1roko.sdjupocket.ui.component.SegmentedTextSwitch
import com.sh1roko.sdjupocket.ui.component.charts.BarChart
import com.sh1roko.sdjupocket.ui.component.charts.CalendarHeatmap
import com.sh1roko.sdjupocket.ui.component.charts.ChartPoint
import com.sh1roko.sdjupocket.ui.component.charts.LineChart
import com.sh1roko.sdjupocket.ui.viewmodel.BalanceRange
import com.sh1roko.sdjupocket.ui.viewmodel.BarRange
import com.sh1roko.sdjupocket.ui.viewmodel.ElectricityUiState
import com.sh1roko.sdjupocket.ui.viewmodel.ElectricityViewModel
import com.sh1roko.sdjupocket.ui.viewmodel.ElectricityLoginViewModel
import top.yukonga.miuix.kmp.basic.Button
import com.sh1roko.sdjupocket.ui.component.AppCard
import com.sh1roko.sdjupocket.ui.component.PageContent
import com.sh1roko.sdjupocket.ui.theme.ElectricityIcon
import com.sh1roko.sdjupocket.ui.theme.TabScheduleIcon
import com.sh1roko.sdjupocket.ui.theme.pageBackgroundColor
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.BankCards
import top.yukonga.miuix.kmp.icon.extended.ListView
import top.yukonga.miuix.kmp.icon.extended.Location
import top.yukonga.miuix.kmp.icon.extended.Recent
import top.yukonga.miuix.kmp.icon.extended.Scan
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.time.LocalDate
import java.util.Locale
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay

/**
 * 宿舍用电页（M4）：
 * - 顶部两卡：剩余电量 + 还能用几天 / 昨日用电 + 约多少钱
 * - 柱状图卡：日 / 周 / 月
 * - 日历热力图卡：当月每天用电量
 * - 余额折线卡：7 / 30 / 90 天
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
    BackHandler(enabled = active && configuring) { configuring = false }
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
                    RuntimeApkImporter.Result.READY -> "运行时已准备好"
                    RuntimeApkImporter.Result.UNSUPPORTED_DEVICE -> "当前设备暂不支持此运行时"
                    RuntimeApkImporter.Result.INVALID_FILE -> "无法读取安装包，请重新选择"
                    RuntimeApkImporter.Result.FILE_TOO_LARGE -> "安装包过大，请重新选择"
                    RuntimeApkImporter.Result.UNRECOGNIZED_PACKAGE -> "安装包版本不匹配，请选择 WeAppDev 1.1.0 测试版"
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
        modifier = modifier,
    ) { showingConfig ->
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = pageBackgroundColor(),
            topBar = {
                SmallTopAppBar(
                    title = if (showingConfig) "用电配置" else "宿舍用电",
                    color = pageBackgroundColor(),
                    navigationIcon = { BackAction { if (showingConfig) configuring = false else onBack() } },
                    actions = {
                        if (!showingConfig) {
                            RefreshAction(refreshing = state.refreshing || state.loading) { viewModel.load(true) }
                            TopBarAction("配置") { configuring = true }
                        }
                    },
                )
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
                            "选择 WeAppDev 安装包以检查兼容性。",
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
                    EmptyChartCard("当月用电", TabScheduleIcon)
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
                        hint = data.estimatedDays?.let { "按 7 天用量还能用 " + format1(it) + " 天" }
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

                // 用电趋势（日月周）
                SectionCard {
                    FeatureCardHeader("用电趋势", MiuixIcons.ListView)
                    Spacer(modifier = Modifier.height(8.dp))
                    SegmentedTextSwitch(
                        options = BarRange.entries.map { it.label },
                        selectedIndex = BarRange.entries.indexOf(state.barRange),
                        onSelect = { index -> viewModel.setBarRange(BarRange.entries[index]) },
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    val series = when (state.barRange) {
                        BarRange.Day -> data.dailySeries
                        BarRange.Week -> data.weeklySeries
                        BarRange.Month -> data.monthlySeries
                    }
                    BarChart(
                        points = series.map { ChartPoint(it.label, it.value) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(150.dp),
                        valueSuffix = " 度",
                    )
                    Text(
                        text = "点击柱子查看该时段用电量",
                        style = MiuixTheme.textStyles.footnote2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                // 日历热力图
                SectionCard {
                    FeatureCardHeader("当月用电", TabScheduleIcon)
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = data.heatmapMonthLabel,
                        style = MiuixTheme.textStyles.footnote2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    val now = LocalDate.now()
                    CalendarHeatmap(
                        year = now.year,
                        month = now.monthValue,
                        values = data.monthHeatmap,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "颜色越深表示当天用电越多",
                        style = MiuixTheme.textStyles.footnote2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                // 余额折线
                SectionCard {
                    FeatureCardHeader("余额变化", MiuixIcons.BankCards)
                    Spacer(modifier = Modifier.height(8.dp))
                    SegmentedTextSwitch(
                        options = BalanceRange.entries.map { it.label },
                        selectedIndex = BalanceRange.entries.indexOf(state.balanceRange),
                        onSelect = { index -> viewModel.setBalanceRange(BalanceRange.entries[index]) },
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    val filtered = data.balanceSeries.takeLast(state.balanceRange.days)
                    LineChart(
                        values = filtered.map { it.balance.toFloat() },
                        labels = filtered.map { it.date },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(130.dp),
                    )
                    Text(
                        text = "点击或拖动曲线查看当天剩余电量",
                        style = MiuixTheme.textStyles.footnote2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }

                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    text = "数据更新于 " + data.updatedAt + " · 房间 " + data.roomId,
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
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
            desc = "令牌有效期约 2 小时。点下面按钮打开微信「电机一卡通」，App 会自动接收新令牌。"
            actionLabel = "打开 电机一卡通"
        }

        state.moduleActive -> {
            title = "LSPosed 模块已激活"
            desc = "正在等待微信「电机一卡通」登录令牌：在微信打开 电机一卡通 小程序即可自动同步。"
            actionLabel = "打开 电机一卡通"
        }

        else -> {
            title = "实时用电需要 LSPosed 模块"
            desc = "未检测到模块心跳：请在 LSPosed 中启用本模块并勾选微信，" +
                "然后打开微信「电机一卡通」小程序；也可以直接用微信查看。"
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
