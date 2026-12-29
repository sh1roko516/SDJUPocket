package com.sh1roko.sdjupocket.ui.screen.station

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.sh1roko.sdjupocket.data.remote.station.StationPage
import com.sh1roko.sdjupocket.di.ServiceLocator
import com.sh1roko.sdjupocket.modules.stationReader
import com.sh1roko.sdjupocket.ui.component.BusyButtonText
import com.sh1roko.sdjupocket.ui.component.InkScaffold
import com.sh1roko.sdjupocket.ui.component.PageContent
import com.sh1roko.sdjupocket.ui.component.resultEntrance
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField

@Composable
internal fun AddParcelScreen(onBack: () -> Unit, active: Boolean, onSubmitting: (Boolean) -> Unit) {
    val session = ServiceLocator.sessionStore
    val account = session.stationAccounts.collectAsState().value
    val original = remember { account }
    val reader = stationReader(original)
    val profile = original.activeProfile?.takeIf { account === original }
    val focus = LocalFocusManager.current
    var input by remember { mutableStateOf(TextFieldValue()) }
    // A rotation or process restart must not resubmit a waybill.
    var submitted by remember { mutableStateOf<String?>(null) }
    var outcome by remember { mutableStateOf<PickupResult?>(null) }
    var verification by remember { mutableStateOf(false) }
    val number = input.text.trim()
    // Leaving while the initial submission is in flight would drop the only record of
    // what was sent. Verification still allows leaving because it waits on the user.
    val submitting = active && profile != null && submitted != null && !verification
    DisposableEffect(submitting) {
        onSubmitting(submitting)
        onDispose { onSubmitting(false) }
    }
    BackHandler(enabled = submitting) { /* Wait for the first result before leaving. */ }
    InkScaffold(
        title = if (verification) "淘宝验证" else "添加包裹",
        onBack = { if (!submitting) onBack() },
    ) { insets ->
        if (!active) return@InkScaffold
        if (account !== original) {
            PageContent(insets) {
                PickupCard {
                    PickupNote(if (submitted == null) "淘宝账号已改变，请返回驿站重新打开。"
                        else "淘宝账号已改变，无法确认之前的添加结果。请先核对原账号的待取列表。")
                }
            }
            return@InkScaffold
        }
        Box(Modifier.fillMaxSize().imePadding()) {
            val request = submitted
            if (request != null && profile != null) {
                StationDocument(
                    page = StationPage.Add,
                    profile = profile,
                    waybill = request,
                    modifier = Modifier.fillMaxSize().padding(insets),
                    onVerification = { verification = true },
                ) {
                    if (it is PickupResult.Search || it == PickupResult.Unconfirmed) reader?.invalidate(parcelsChanged = true)
                    outcome = it
                    verification = false
                    submitted = null
                    if (it == PickupResult.LoginRequired) expireStation(profile)
                }
            }
            if (!verification) PageContent(insets, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when {
                    profile == null -> PickupCard {
                        PickupNote("请返回驿站，重新登录淘宝账号。")
                    }
                    outcome == PickupResult.Unconfirmed -> PickupCard {
                        PickupNote("暂时无法确认添加结果，请返回驿站刷新待取列表，避免重复添加。")
                    }
                    else -> {
                        TextField(
                            value = input,
                            onValueChange = { if (it.text.length <= 50) input = it },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = request == null && outcome !is PickupResult.Search,
                            label = "快递运单号",
                            useLabelAsPlaceholder = true,
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                        )
                        PickupNote(
                            if (number.isNotEmpty() && !StationPage.validWaybill(number)) "请输入 6 至 50 位运单号，可含字母、数字、短横线和下划线。"
                            else "仅添加本人的包裹。点击后将运单号提交给淘宝，如需核验收件身份，请在官方验证界面操作。",
                        )
                        Button(
                            onClick = {
                                focus.clearFocus()
                                outcome = null
                                if (reader != null && session.stationAccounts.value === original) submitted = number
                            },
                            enabled = reader != null && request == null &&
                                StationPage.validWaybill(number) && outcome !is PickupResult.Search,
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColorsPrimary(),
                        ) { BusyButtonText(request != null, "搜索并添加", "查询中…") }
                    }
                }
                when (val result = outcome) {
                    is PickupResult.Search -> {
                        ParcelCard(result.parcel, Modifier.resultEntrance())
                        Button(onClick = { input = TextFieldValue(); outcome = null }, modifier = Modifier.fillMaxWidth()) {
                            Text("继续添加")
                        }
                    }
                    is PickupResult.Error -> Box(Modifier.resultEntrance()) { PickupNote(result.message) }
                    else -> Unit
                }
                if (outcome != null || profile == null) {
                    Button(onClick = onBack, modifier = Modifier.fillMaxWidth()) { Text("返回驿站") }
                }
            }
        }
    }
}
