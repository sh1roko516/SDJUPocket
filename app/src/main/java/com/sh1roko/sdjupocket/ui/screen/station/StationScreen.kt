package com.sh1roko.sdjupocket.ui.screen.station

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sh1roko.sdjupocket.data.remote.station.StationPage
import com.sh1roko.sdjupocket.data.remote.station.StationProfiles
import com.sh1roko.sdjupocket.di.ServiceLocator
import com.sh1roko.sdjupocket.ui.component.AnimatedDetailPage
import com.sh1roko.sdjupocket.ui.component.AppCard
import com.sh1roko.sdjupocket.ui.component.InkScaffold
import com.sh1roko.sdjupocket.ui.component.PageContent
import com.sh1roko.sdjupocket.ui.component.RefreshAction
import com.sh1roko.sdjupocket.ui.component.SecureWindow
import com.sh1roko.sdjupocket.ui.component.TopBarAction
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

private enum class Detail { Account, Add }

@Composable
internal fun StationScreen(onBack: () -> Unit, active: Boolean) {
    SecureWindow()
    var detail by rememberSaveable { mutableStateOf<Detail?>(null) }
    var submitting by remember { mutableStateOf(false) }
    val close = { detail = null }
    AnimatedDetailPage(
        target = detail,
        isDetail = { it != null },
        label = "pickup",
        active = active && !submitting,
        previousPage = { null },
        onBack = close,
    ) { page ->
        val visible = active && detail == page
        when (page) {
            Detail.Account -> TaobaoAccountScreen(close, active = visible)
            Detail.Add -> AddParcelScreen(close, active = visible) { submitting = it }
            null -> StationHome(
                onBack = onBack,
                active = visible,
                openAccount = { detail = Detail.Account },
                addParcel = { detail = Detail.Add },
            )
        }
    }
}

internal fun expireStation(profile: String) {
    if (ServiceLocator.sessionStore.detachStation(profile)) StationProfiles.clear(profile)
}

@Composable
private fun StationHome(active: Boolean, onBack: () -> Unit, openAccount: () -> Unit, addParcel: () -> Unit) {
    val session = ServiceLocator.sessionStore
    val counts: StationCountModel = viewModel()
    var resumed by remember { mutableStateOf(false) }
    var expired by remember(active) { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        resumed = true
        onPauseOrDispose { resumed = false }
    }
    val profile = if (expired) null else session.stationProfile?.takeIf { session.stationLinked }
    // A backgrounded or hidden page must discard its expired identity barcode.
    var identity by remember(profile, refresh, active, resumed) { mutableStateOf<PickupResult?>(null) }
    var packages by remember(profile, refresh, active, resumed) { mutableStateOf<PickupResult?>(null) }
    InkScaffold(
        title = "菜鸟驿站",
        onBack = onBack,
        actions = {
            if (profile != null) RefreshAction(identity == null || packages == null) { refresh++ }
            TopBarAction("账号", onClick = openAccount)
        },
    ) { insets ->
        if (!active || !resumed) return@InkScaffold
        if (profile == null) {
            PageContent(insets) {
                PickupCard {
                    Text(if (expired) "淘宝登录已失效" else "登录淘宝，查看取件信息", style = MiuixTheme.textStyles.title4)
                    Spacer(Modifier.height(8.dp))
                    PickupNote("身份码、待取包裹和添加包裹使用同一个淘宝账号。")
                    Spacer(Modifier.height(16.dp))
                    Button(onClick = openAccount, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColorsPrimary()) {
                        Text("前往淘宝账号")
                    }
                }
            }
            return@InkScaffold
        }
        key(profile, refresh) {
            fun expire() {
                expired = true
                expireStation(profile)
            }
            LaunchedEffect(identity) {
                if (identity is PickupResult.Identity) {
                    delay(150_000L)
                    identity = null
                }
            }
            Box(Modifier.fillMaxSize()) {
                if (identity == null) {
                    StationDocument(StationPage.Identity, profile, Modifier.fillMaxSize()) {
                        if (it == PickupResult.LoginRequired) expire() else identity = it
                    }
                }
                if (packages == null) {
                    StationDocument(StationPage.Pending, profile, Modifier.fillMaxSize()) {
                        counts.accept(profile, it)
                        if (it == PickupResult.LoginRequired) expire() else packages = it
                    }
                }
                val list = packages
                LazyColumn(
                    modifier = Modifier.align(Alignment.TopCenter).widthIn(max = 680.dp).fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = 16.dp, end = 16.dp,
                        top = insets.calculateTopPadding() + 12.dp,
                        bottom = insets.calculateBottomPadding() + 16.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item {
                        PickupCard {
                            Text("身份码", style = MiuixTheme.textStyles.title4)
                            Spacer(Modifier.height(10.dp))
                            when (val code = identity) {
                                is PickupResult.Identity -> {
                                    Image(
                                        bitmap = code.bitmap.asImageBitmap(),
                                        contentDescription = "淘宝取件身份码",
                                        contentScale = ContentScale.FillBounds,
                                        filterQuality = FilterQuality.None,
                                        modifier = Modifier.fillMaxWidth().height(128.dp)
                                            .background(Color.White, RoundedCornerShape(12.dp)).padding(12.dp),
                                    )
                                    Spacer(Modifier.height(10.dp))
                                    PickupNote("请向驿站工作人员出示，停留期间自动刷新")
                                }
                                is PickupResult.Error -> Retry(code.message) { identity = null }
                                else -> PickupNote("正在获取身份码…")
                            }
                        }
                    }
                    item {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                when {
                                    list !is PickupResult.Packages -> "待取包裹"
                                    list.limited -> "待取包裹 · 前 ${list.rows.size} 件"
                                    else -> "待取包裹 · ${list.rows.size}"
                                },
                                style = MiuixTheme.textStyles.title4,
                                modifier = Modifier.weight(1f).padding(start = 8.dp),
                            )
                            TopBarAction("添加包裹", onClick = addParcel)
                        }
                    }
                    when (list) {
                        is PickupResult.Packages -> {
                            if (list.rows.isEmpty()) item { PickupCard { PickupNote("暂无待取包裹") } }
                            items(list.rows) { ParcelCard(it) }
                        }
                        is PickupResult.Error -> item { PickupCard { Retry(list.message) { packages = null } } }
                        else -> item { PickupCard { PickupNote("正在查询待取包裹…") } }
                    }
                }
            }
        }
    }
}

@Composable
internal fun PickupCard(content: @Composable () -> Unit) {
    AppCard(modifier = Modifier.fillMaxWidth(), insideMargin = PaddingValues(16.dp)) { content() }
}

@Composable
private fun Retry(message: String, retry: () -> Unit) {
    PickupNote(message)
    TopBarAction("重试", onClick = retry)
}

@Composable
internal fun ParcelCard(parcel: Parcel) {
    PickupCard {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (parcel.station.isNotBlank()) PickupNote(parcel.station)
            if (parcel.title.isNotBlank()) Text(parcel.title, style = MiuixTheme.textStyles.title2)
            if (parcel.detail.isNotBlank()) PickupNote(parcel.detail)
        }
    }
}

@Composable
internal fun PickupNote(text: String) {
    Text(text, style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
}
