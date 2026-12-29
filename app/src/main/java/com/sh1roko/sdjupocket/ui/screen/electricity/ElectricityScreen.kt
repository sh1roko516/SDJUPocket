package com.sh1roko.sdjupocket.ui.screen.electricity

import com.sh1roko.sdjupocket.ui.component.AnimatedReading
import com.sh1roko.sdjupocket.ui.component.LoadingHint
import com.sh1roko.sdjupocket.ui.component.SettingsReveal
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.ui.draw.clipToBounds
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sh1roko.sdjupocket.data.local.ElecTokenStore
import com.sh1roko.sdjupocket.data.repository.BalanceRange
import com.sh1roko.sdjupocket.data.repository.BarRange
import com.sh1roko.sdjupocket.data.repository.ElectricityRepository
import com.sh1roko.sdjupocket.ui.component.AnimatedDetailPage
import com.sh1roko.sdjupocket.ui.component.AppCard
import com.sh1roko.sdjupocket.ui.component.FeatureCardHeader
import com.sh1roko.sdjupocket.ui.component.FeatureIcon
import com.sh1roko.sdjupocket.ui.component.InkScaffold
import com.sh1roko.sdjupocket.ui.component.PageContent
import com.sh1roko.sdjupocket.ui.component.QueryStatusCard
import com.sh1roko.sdjupocket.ui.component.RefreshAction
import com.sh1roko.sdjupocket.ui.component.SegmentedTextSwitch
import com.sh1roko.sdjupocket.ui.component.SettingNavRow
import com.sh1roko.sdjupocket.ui.component.TopBarAction
import com.sh1roko.sdjupocket.ui.component.busyShine
import com.sh1roko.sdjupocket.ui.component.charts.BarChart
import com.sh1roko.sdjupocket.ui.component.charts.CalendarHeatmap
import com.sh1roko.sdjupocket.ui.component.charts.ChartPoint
import com.sh1roko.sdjupocket.ui.component.charts.LineChart
import com.sh1roko.sdjupocket.ui.component.resultEntrance
import com.sh1roko.sdjupocket.ui.theme.ElectricityIcon
import com.sh1roko.sdjupocket.ui.theme.TabScheduleIcon
import com.sh1roko.sdjupocket.ui.viewmodel.ElectricityUiState
import com.sh1roko.sdjupocket.ui.viewmodel.ElectricityViewModel
import com.sh1roko.sdjupocket.ui.viewmodel.SamplePreview
import com.sh1roko.sdjupocket.ui.viewmodel.validatedRoomNumber
import java.util.Locale
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.BankCards
import top.yukonga.miuix.kmp.icon.extended.ListView
import top.yukonga.miuix.kmp.icon.extended.Location
import top.yukonga.miuix.kmp.icon.extended.Recent
import top.yukonga.miuix.kmp.icon.extended.Scan
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 宿舍用电页（M4）：
 * - 顶部两卡：剩余电量 + 还能用几天 / 昨日用电 + 约多少钱
 * - 趋势图：日 / 周 / 月，可以一段一段往前翻看更早的数据
 * - 日历热力图：每天的用电量，可以往前翻月
 * - 余额折线：7 天 ~ 1 年、全部历史
 * 本地保存 2026-09-01 起的用电记录；近期之外的月份在拿到令牌后后台补全。
 * 数据源未接入时显示空态（不崩溃），debug 下可预览示例数据验证图表。
 */
@Composable
fun ElectricityScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = true,
    viewModel: ElectricityViewModel = viewModel(),
) {
    val live by key(viewModel) { viewModel.uiState.collectAsState() }
    var preview by remember(viewModel) { mutableStateOf<ElectricityUiState?>(null) }
    val state = preview ?: live
    val data = state.data
    var configuring by rememberSaveable { mutableStateOf(false) }
    val readingsScroll = rememberScrollState()
    if (active) LifecycleResumeEffect(viewModel) {
        viewModel.syncModuleState()
        onPauseOrDispose { }
    }

    AnimatedDetailPage(
        target = configuring,
        isDetail = { it },
        label = "electricity settings",
        previousPage = { false },
        active = active,
        onBack = { configuring = false },
        modifier = modifier,
    ) { showingConfig ->
        if (showingConfig) {
            ElectricitySettings(state, viewModel, active && configuring) { configuring = false }
            return@AnimatedDetailPage
        }
        InkScaffold(
            title = if (preview != null) "示例预览" else "宿舍用电",
            onBack = onBack,
            actions = {
                if (preview != null) TopBarAction("退出预览") { preview = null }
                else {
                    if (state.roomNo.isNotBlank()) RefreshAction(state.loading) { viewModel.load(true) }
                    TopBarAction("配置") { configuring = true }
                }
            },
        ) { innerPadding ->
            PageContent(insets = innerPadding, scrollState = readingsScroll) {
                state.error?.takeIf { data.available }?.let { error ->
                    Text(
                        text = error,
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.error,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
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
                    QueryStatusCard(
                        subject = "用电", loading = state.loading,
                        message = state.error ?: data.message,
                        onRetry = { viewModel.load(true) },
                        onConfigure = { configuring = true },
                    ) {
                        Spacer(modifier = Modifier.height(12.dp))
                        Button(onClick = { preview = SamplePreview.electricity() }) {
                            Text("预览示例数据（不保存）")
                        }
                    }
                    return@PageContent
                }

                Row(
                    modifier = Modifier.fillMaxWidth().resultEntrance(),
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
                        TopBarAction("更早", enabled = state.trend.canGoEarlier) {
                            if (preview == null) viewModel.showEarlierBars()
                            else preview = state.copy(barOffset = state.barOffset + 1).withCharts()
                        }
                        TopBarAction("较近", enabled = state.barOffset > 0) {
                            if (preview == null) viewModel.showLaterBars()
                            else preview = state.copy(barOffset = state.barOffset - 1).withCharts()
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    SegmentedTextSwitch(
                        options = BarRange.entries.map { it.label },
                        selectedIndex = BarRange.entries.indexOf(state.barRange),
                        onSelect = { index ->
                            val range = BarRange.entries[index]
                            if (preview == null) viewModel.setBarRange(range)
                            else preview = state.copy(barRange = range, barOffset = 0).withCharts()
                        },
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
                            points = remember(state.trend) { state.trend.points.map {
                                ChartPoint(it.label, it.value, partial = it.partial, detail = it.detail)
                            } },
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
                        TopBarAction("上月", enabled = state.heatmap.canGoEarlier) {
                            if (preview == null) viewModel.showEarlierMonth()
                            else preview = state.copy(heatmapOffset = state.heatmapOffset + 1).withCharts()
                        }
                        TopBarAction("下月", enabled = state.heatmapOffset > 0) {
                            if (preview == null) viewModel.showLaterMonth()
                            else preview = state.copy(heatmapOffset = state.heatmapOffset - 1).withCharts()
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    AnimatedContent(
                        targetState = state.heatmap,
                        modifier = Modifier.clipToBounds(),
                        contentKey = { it.year * 12 + it.month },
                        transitionSpec = {
                            val forward = targetState.year * 12 + targetState.month >
                                initialState.year * 12 + initialState.month
                            val direction = if (forward) 1 else -1
                            (slideInHorizontally(tween(250)) { direction * it / 5 } + fadeIn(tween(190, 45)))
                                .togetherWith(slideOutHorizontally(tween(195)) { -direction * it / 5 } + fadeOut(tween(135)))
                        },
                        label = "usage month",
                    ) { month ->
                        Column {
                            Text(
                                text = month.year.toString() + " 年 " + month.month + " 月",
                                style = MiuixTheme.textStyles.footnote2,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            CalendarHeatmap(
                                year = month.year,
                                month = month.month,
                                values = month.values,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = if (month.values.isEmpty()) "这个月暂无用电记录" else "颜色越深表示当天用电越多",
                                style = MiuixTheme.textStyles.footnote2,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            )
                        }
                    }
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
                        onSelect = { index ->
                            val range = BalanceRange.entries[index]
                            if (preview == null) viewModel.setBalanceRange(range)
                            else preview = state.copy(balanceRange = range).withCharts()
                        },
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    if (state.balance.size < 2) {
                        Text(
                            text = state.balance.singleOrNull()?.let { it.date + " 剩余 " + format1(it.balance) + " 度" }
                                ?: "这段时间暂无余额记录",
                            style = MiuixTheme.textStyles.footnote1,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    } else {
                        LineChart(
                            values = remember(state.balance) { state.balance.map { it.balance.toFloat() } },
                            labels = remember(state.balance) { state.balance.map { it.date } },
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
                }

                Spacer(modifier = Modifier.height(16.dp))
                if (!state.loading && state.error == null && state.source == ElectricityRepository.Source.NONE) {
                    data.message?.takeIf { it.isNotBlank() }?.let {
                        Text(it, style = MiuixTheme.textStyles.footnote2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                        Spacer(Modifier.height(6.dp))
                    }
                }
                SettingsReveal(state.backfilling) {
                    LoadingHint("正在补全更早的用电记录")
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
                        else -> if (preview == null) "数据源：本地缓存 · 可点击右上角刷新" else "示例数据，仅供预览"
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
        AnimatedReading(value) {
            Text(it, style = MiuixTheme.textStyles.title2, color = MiuixTheme.colorScheme.onSurface)
        }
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

@Composable
private fun ElectricitySettings(
    state: ElectricityUiState,
    viewModel: ElectricityViewModel,
    active: Boolean,
    onBack: () -> Unit,
) {
    var accountOpen by rememberSaveable { mutableStateOf(false) }
    // Keep the draft and scroll position outside the animated destination.
    var room by rememberSaveable(state.roomNo, stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(state.roomNo))
    }
    val scroll = rememberScrollState()
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val closeAccount = {
        accountOpen = false
        viewModel.syncModuleState()
    }
    val valid = validatedRoomNumber(room.text) != null
    fun save() {
        if (viewModel.saveRoomNo(room.text, state.roomNo)) {
            focus.clearFocus()
            onBack()
        } else {
            viewModel.syncModuleState()
            Toast.makeText(context, "未保存，请核对当前房间号后重试", Toast.LENGTH_SHORT).show()
        }
    }

    AnimatedDetailPage(
        target = accountOpen,
        isDetail = { it },
        label = "electricity linked account",
        previousPage = { false },
        active = active,
        onBack = closeAccount,
    ) { showingAccount ->
        if (showingAccount) {
            WeChatAccountScreen(
                onBack = closeAccount,
                active = active && accountOpen,
                onConnected = {
                    closeAccount()
                    if (state.roomNo.isNotBlank() && room.text == state.roomNo) onBack()
                },
            )
            return@AnimatedDetailPage
        }
        InkScaffold(title = "用电配置", onBack = onBack, modifier = Modifier.imePadding()) { insets ->
            PageContent(insets, scrollState = scroll, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SectionCard {
                    FeatureCardHeader("宿舍房间号", MiuixIcons.Location)
                    Spacer(Modifier.height(12.dp))
                    TextField(
                        value = room,
                        onValueChange = { room = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = "6 位房间号，如 131602",
                        useLabelAsPlaceholder = true,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { if (valid) save() else focus.clearFocus() }),
                    )
                    SettingsReveal(room.text.isNotBlank() && !valid) {
                        Text("房间号应为 6 位数字", color = MiuixTheme.colorScheme.error,
                            style = MiuixTheme.textStyles.footnote1, modifier = Modifier.padding(top = 6.dp))
                    }
                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = ::save, enabled = valid, modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColorsPrimary(),
                    ) { Text(if (room.text == state.roomNo && valid) "查询用电" else "保存并查询") }
                }
                AppCard(modifier = Modifier.fillMaxWidth(), insideMargin = PaddingValues(vertical = 2.dp)) {
                    SettingNavRow(
                        "微信小程序账号", subtitle = "扫码登录与运行时管理",
                        leading = { FeatureIcon(MiuixIcons.Scan) },
                        onClick = {
                            focus.clearFocus()
                            accountOpen = true
                        },
                    )
                }
                ModuleStatusCard(state, onOpenWeixin = { openWeixinElectricity(context) })
            }
        }
    }
}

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
        state.tokenStatus == ElecTokenStore.TokenStatus.VALID && data.available && state.source == ElectricityRepository.Source.ELEC_API -> {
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
            title = "用电服务已授权"
            val cacheNote = if (data.updatedAt.isNotBlank()) "（本地缓存更新于 " + data.updatedAt + "）" else ""
            desc = when {
                state.roomNo.isBlank() -> "填写并保存房间号后即可查询。"
                state.loading -> "正在查询用电数据…"
                !state.elecError.isNullOrBlank() -> state.elecError + cacheNote
                else -> "可点击上方的查询按钮更新用电数据。" + cacheNote
            }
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
            desc = "可前往「微信小程序账号」扫码登录，也可以直接在微信中查看。"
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
            modifier = Modifier.busyShine(state.loading && !data.available && state.roomNo.isNotBlank()),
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
    if (remainingMillis < 60_000L) return "，剩余不足 1 分钟"
    val minutes = remainingMillis / 60_000L
    return if (minutes >= 60L) {
        "，剩余 " + (minutes / 60L) + " 小时 " + (minutes % 60L) + " 分钟"
    } else {
        "，剩余 " + minutes + " 分钟"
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
