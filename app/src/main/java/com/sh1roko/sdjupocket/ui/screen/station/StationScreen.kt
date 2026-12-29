package com.sh1roko.sdjupocket.ui.screen.station

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import com.sh1roko.sdjupocket.data.remote.station.StationPage
import com.sh1roko.sdjupocket.data.remote.station.StationProfiles
import com.sh1roko.sdjupocket.di.ServiceLocator
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.stationReader
import com.sh1roko.sdjupocket.ui.component.AnimatedDetailPage
import com.sh1roko.sdjupocket.ui.component.AnimatedReading
import com.sh1roko.sdjupocket.ui.component.AppCard
import com.sh1roko.sdjupocket.ui.component.InkScaffold
import com.sh1roko.sdjupocket.ui.component.LoadingHint
import com.sh1roko.sdjupocket.ui.component.PageContent
import com.sh1roko.sdjupocket.ui.component.QueryPlaceholder
import com.sh1roko.sdjupocket.ui.component.RefreshAction
import com.sh1roko.sdjupocket.ui.component.SecureWindow
import com.sh1roko.sdjupocket.ui.component.TopBarAction
import com.sh1roko.sdjupocket.ui.component.resultEntrance
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.sh1roko.sdjupocket.ui.screen.moduleOwner

private enum class Detail { Account, Add }

// A paused window can miss a full disable/re-enable cycle. Retire the form with its
// original view owner so it cannot re-submit a waybill to a replacement WebView.
@Composable
internal fun StationScreen(onBack: () -> Unit, active: Boolean) = key(moduleOwner(Builtin.StationView)) {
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
    var resumed by remember { mutableStateOf(false) }
    val account = session.stationAccounts.collectAsState().value
    var expired by remember(active) { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        resumed = true
        onPauseOrDispose { resumed = false }
    }
    val profile = account.activeProfile
    // A backgrounded or hidden page must discard its expired identity barcode.
    var identity by remember(profile, active, resumed) { mutableStateOf<PickupResult?>(null) }
    val reader = if (active && resumed) stationReader(account) else null
    // A submission from another window discards just this list, not the identity barcode.
    // Ordinary reads must not cause each window to trigger a new read in the other.
    val revision = key(reader) { reader?.state?.collectAsState()?.value?.parcelRevision }
    var packages by remember(account, reader, revision) { mutableStateOf<PickupResult?>(null) }
    InkScaffold(
        title = "菜鸟驿站",
        onBack = onBack,
        actions = {
            if (profile != null) RefreshAction(identity == null || packages == null) {
                identity = null
                packages = null
            }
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
        key(account) {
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
                if (packages == null && reader != null) key(revision) {
                    PendingDocument(reader, profile, Modifier.fillMaxSize()) {
                        // A cross-origin frame can look like an authentication redirect. Only
                        // the identity document can expire the account, never a late list.
                        packages = if (it == PickupResult.LoginRequired) {
                            PickupResult.Error("无法验证待取列表，请重试或在账号页核对淘宝登录状态")
                        } else it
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
                    item("identity") {
                        IdentityCard(identity) { identity = null }
                    }
                    item("header") {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            val heading = when {
                                list !is PickupResult.Packages -> "待取包裹"
                                list.limited -> "待取包裹 · 前 ${list.rows.size} 件"
                                else -> "待取包裹 · ${list.rows.size}"
                            }
                            Box(Modifier.weight(1f).padding(start = 8.dp)) {
                                AnimatedReading(heading) { Text(it, style = MiuixTheme.textStyles.title4) }
                            }
                            TopBarAction("添加包裹", onClick = addParcel)
                        }
                    }
                    when (list) {
                        is PickupResult.Packages -> {
                            if (list.rows.isEmpty()) item("empty") {
                                PickupCard(Modifier.animateItem(fadeInSpec = tween(190, 45), fadeOutSpec = tween(90))) { PickupNote("暂无待取包裹") }
                            }
                            // Use local positions, never pickup codes or names as saveable keys.
                            items(list.rows.size, key = { "parcel-$it" }) { index ->
                                ParcelCard(
                                    list.rows[index],
                                    Modifier.animateItem(
                                        fadeInSpec = tween(210, 45 + index.coerceAtMost(4) * 32),
                                        placementSpec = tween(230), fadeOutSpec = null,
                                    ),
                                )
                            }
                        }
                        is PickupResult.Error -> item("error") {
                            PickupCard(Modifier.animateItem(fadeInSpec = tween(190, 45), fadeOutSpec = tween(90))) { Retry(list.message) { packages = null } }
                        }
                        else -> item("loading") {
                            QueryPlaceholder("正在查询待取包裹…", Modifier.animateItem(fadeOutSpec = tween(90)), rows = 2)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun IdentityCard(code: PickupResult?, retry: () -> Unit) {
    PickupCard {
        Text("身份码", style = MiuixTheme.textStyles.title4)
        Spacer(Modifier.height(10.dp))
        val frame = Modifier.fillMaxWidth().height(128.dp)
        Column(Modifier.fillMaxWidth().animateContentSize(tween(210))) {
            when (code) {
                is PickupResult.Identity -> {
                    Image(
                        bitmap = code.bitmap.asImageBitmap(),
                        contentDescription = "淘宝取件身份码",
                        contentScale = ContentScale.FillBounds,
                        filterQuality = FilterQuality.None,
                        modifier = frame.resultEntrance(rise = 0.dp)
                            .background(Color.White, RoundedCornerShape(12.dp)).padding(12.dp),
                    )
                }
                is PickupResult.Error -> Column(Modifier.resultEntrance()) { Retry(code.message, retry) }
                else -> {
                    Box(
                        frame.background(MiuixTheme.colorScheme.primary.copy(alpha = 0.06f), RoundedCornerShape(12.dp)),
                        contentAlignment = Alignment.Center,
                    ) { LoadingHint("正在获取身份码") }
                }
            }
            if (code !is PickupResult.Error) {
                Spacer(Modifier.height(10.dp))
                PickupNote("请向驿站工作人员出示，停留期间自动刷新")
            }
        }
    }
}

@Composable
internal fun PickupCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    AppCard(modifier = modifier.fillMaxWidth(), insideMargin = PaddingValues(16.dp)) { content() }
}

@Composable
private fun Retry(message: String, retry: () -> Unit) {
    PickupNote(message)
    TopBarAction("重试", onClick = retry)
}

@Composable
internal fun ParcelCard(parcel: Parcel, modifier: Modifier = Modifier) {
    PickupCard(modifier) {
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
