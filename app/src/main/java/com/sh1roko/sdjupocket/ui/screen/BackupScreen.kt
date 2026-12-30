package com.sh1roko.sdjupocket.ui.screen

import com.sh1roko.sdjupocket.ui.component.BusyButtonText
import com.sh1roko.sdjupocket.ui.component.SettingsReveal
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.sh1roko.sdjupocket.data.backup.BackupFailure
import com.sh1roko.sdjupocket.di.ServiceLocator
import com.sh1roko.sdjupocket.ui.component.SegmentedTextSwitch
import com.sh1roko.sdjupocket.ui.component.SettingSwitchRow
import com.sh1roko.sdjupocket.ui.component.SettingsRow
import com.sh1roko.sdjupocket.ui.component.SettingsRowDivider
import com.sh1roko.sdjupocket.ui.component.SettingsSection
import com.sh1roko.sdjupocket.ui.component.SubPageScaffold
import com.sh1roko.sdjupocket.ui.component.resultEntrance
import java.io.IOException
import java.time.LocalDate
import javax.crypto.BadPaddingException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal class BackupState {
    var busy by mutableStateOf(false)
    var report by mutableStateOf<String?>(null)
    var failed by mutableStateOf(false)
}

@Composable
internal fun BackupScreen(onBack: () -> Unit, state: BackupState, restoreOnOpen: Boolean = false, onMerged: () -> Unit) {
    // Keep the operation alive until it reports success or failure. A normal back gesture
    // should not leave a partially written backup or hide the result of a database merge.
    val context = LocalContext.current
    val back: () -> Unit = {
        if (state.busy) Toast.makeText(context, "正在处理备份，请稍候", Toast.LENGTH_SHORT).show()
        else onBack()
    }
    BackHandler(enabled = state.busy, onBack = back)
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) {
        if (!state.busy) {
            state.report = null
            state.failed = false
        }
    }
    val settings = com.sh1roko.sdjupocket.data.local.SettingsStore.get(LocalContext.current)
    val focus = LocalFocusManager.current
    val session = ServiceLocator.sessionStore
    val repository = remember { ServiceLocator.backupRepository(settings) }
    var importing by rememberSaveable { mutableStateOf(restoreOnOpen) }
    var includeAppearance by remember { mutableStateOf(!repository.schoolDataOnly) }
    val wallpaper by settings.wallpaper.image.collectAsState()
    val hasSource by settings.wallpaper.hasSource.collectAsState()
    var includeWallpaper by remember { mutableStateOf(!repository.schoolDataOnly) }
    var includeOriginal by remember { mutableStateOf(false) }
    var includeStudy by remember { mutableStateOf(false) }
    // A single retry can omit clock-damaged history. Never remember consent across exports.
    var offerHistoryRetry by remember { mutableStateOf(false) }
    var skipFutureHistory by remember { mutableStateOf(false) }
    // Never persist either field in a Bundle or ViewModel.
    var password by remember { mutableStateOf(TextFieldValue()) }
    var confirmation by remember { mutableStateOf(TextFieldValue()) }
    val valid = password.text.length in 8..128 && password.text.isNotBlank() &&
        (importing || confirmation.text == password.text)

    fun run(uri: Uri?, restore: Boolean) {
        if (uri == null || state.busy) return
        if (!valid || importing != restore) {
            state.failed = true
            state.report = "页面已重建，请重新输入密码并选择文件"
            return
        }
        val secret = password.text.toCharArray()
        val study = includeStudy
        val appearance = includeAppearance
        val images = includeWallpaper && (restore || wallpaper != null)
        val original = images && includeOriginal && hasSource
        val skipHistory = !restore && offerHistoryRetry && skipFutureHistory
        offerHistoryRetry = false
        skipFutureHistory = false
        password = TextFieldValue()
        confirmation = TextFieldValue()
        state.busy = true
        state.failed = false
        state.report = null
        scope.launch {
            try {
                state.report = if (restore) {
                    val report = repository.restore(uri, secret, study, appearance, images)
                    if (!repository.isCurrent()) return@launch
                    onMerged()
                    state.failed = report.partial
                    report.message
                } else {
                    repository.export(uri, secret, study, appearance, images, original, skipFutureHistory = skipHistory)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                state.failed = true
                state.report = when (error) {
                    is BackupFailure -> {
                        offerHistoryRetry = !restore && error.maySkipFutureHistory
                        error.message
                    }
                    is BadPaddingException -> "密码不正确或文件已损坏，请核对后重试"
                    is IOException, is SecurityException -> "无法读写文件，请检查文件权限和剩余空间后重试"
                    else -> if (restore) "无法识别备份内容，请检查文件或密码" else "导出失败，请检查本地数据和存储空间"
                }
            } finally {
                secret.fill(' ')
                state.busy = false
            }
        }
    }
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) {
        run(it, false)
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { run(it, true) }

    SubPageScaffold("备份与导出", back, Modifier.imePadding()) {
        SegmentedTextSwitch(
            options = listOf("导出备份", "导入备份"),
            equalWidth = true,
            enabled = !state.busy,
            selectedIndex = if (importing) 1 else 0,
            onSelect = { index ->
                if (!state.busy && (index == 1) != importing) {
                    importing = index == 1
                    offerHistoryRetry = false
                    skipFutureHistory = false
                    includeStudy = false
                    includeOriginal = false
                    password = TextFieldValue()
                    confirmation = TextFieldValue()
                    state.report = null
                    focus.clearFocus()
                }
            },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        )
        SettingsSection(if (importing) "合并到当前校园账号" else "当前校园账号") {
            if (repository.schoolDataOnly) {
                SettingsRow(
                    title = "课表、课程规则与教务记录",
                    subtitle = if (importing) "仅限同校同账号。按学期、规则和教务栏目保留较新记录，考试表格仅补充缺失的场次。"
                    else "包含本校的课表、来源选择和课程规则，以及考试安排、本地考试表格、各学期成绩和培养方案。",
                )
                return@SettingsSection
            }
            SettingsRow(
                title = "教务数据、宿舍用电与校园卡",
                subtitle = if (importing) "仅导入同校同账号备份。自动跳过重复流水，补齐缺失电量和本地表格考试，保留较新的课表、规则、考试、各学期成绩和培养方案。"
                else "包含课表及来源、课程规则、考试安排与本地表格、已公布成绩、培养方案、各房间用电记录、校园卡交易与余额快照。",
            )
            SettingsRowDivider()
            SettingSwitchRow(
                title = if (importing) "恢复个性化设置" else "包含个性化设置",
                checked = includeAppearance,
                enabled = !state.busy,
                onCheckedChange = { includeAppearance = it },
                subtitle = if (importing) "合并工作区，保留较新修订。恢复外观和达达码设置，保留设备安全设置。备份中如有本地提醒，将替换本机规则并全部关闭。"
                else "包括工作区、插件卡片设置和备注、外观、导航与手势、达达码样式和图标、本地提醒规则。不含插件包、授权或提醒执行记录。",
            )
            SettingsRowDivider()
            SettingSwitchRow(
                title = if (importing) "恢复壁纸图片" else "包含壁纸图片",
                checked = includeWallpaper && (importing || wallpaper != null),
                enabled = !state.busy && (importing || wallpaper != null),
                onCheckedChange = { includeWallpaper = it },
                subtitle = when {
                    importing -> "用备份中的壁纸和随附原图替换本机图片。文件没有壁纸时保留当前壁纸。"
                    wallpaper == null -> "当前未设置自定义壁纸"
                    else -> "加密保存当前裁剪后的壁纸，换机后可直接显示。"
                },
            )
            SettingsReveal(!importing && wallpaper != null && includeWallpaper && hasSource) {
                SettingsRowDivider()
                SettingSwitchRow(
                    title = "同时包含壁纸原图",
                    checked = includeOriginal,
                    onCheckedChange = { includeOriginal = it },
                    enabled = !state.busy,
                    subtitle = "恢复后可以重新裁剪。原图可能包含裁剪区域外的内容和拍摄位置等信息。",
                )
            }
            SettingsRowDivider()
            SettingSwitchRow(
                title = if (importing) "恢复学习通账号密码" else "包含学习通账号密码",
                checked = includeStudy,
                enabled = !state.busy && (importing || session.hasStudyPassword),
                onCheckedChange = { includeStudy = it },
                subtitle = when {
                    importing -> "恢复后自动登录。仅导入自己的备份，本机已有账号会保留。"
                    !session.hasStudyPassword -> "使用账号密码登录学习通后可选"
                    else -> "持有文件和备份密码的人可以读取学习通密码。请使用独立的备份密码，切勿分享。"
                },
            )
        }
        SettingsReveal(!importing && offerHistoryRetry) {
            SettingsSection("仅本次导出") {
                SettingSwitchRow(
                    title = "跳过时间异常的历史成绩",
                    checked = skipFutureHistory,
                    onCheckedChange = { skipFutureHistory = it },
                    enabled = !state.busy,
                    subtitle = "仅跳过当前成绩目录以外、采集时间异常的学期。本机记录仍会保留。",
                )
            }
        }
        SettingsSection("备份密码") {
            Column(Modifier.padding(16.dp)) {
                PasswordInput(if (importing) "导出时设置的密码" else "设置密码（8 至 128 位）", password, !state.busy) {
                    password = it
                    state.report = null
                }
                SettingsReveal(password.text.isNotEmpty() && (password.text.length < 8 || password.text.isBlank())) {
                    Text("密码至少需要 8 位，且不能全是空格", color = MiuixTheme.colorScheme.error)
                }
                SettingsReveal(!importing) {
                    PasswordInput("再次输入密码", confirmation, !state.busy) { confirmation = it }
                    SettingsReveal(confirmation.text.isNotEmpty() && confirmation.text != password.text) {
                        Text("两次输入的密码不一致", color = MiuixTheme.colorScheme.error)
                    }
                }
                Text(
                    if (importing) "选择文件后将解密并合并，请只使用自己创建的备份。"
                    else "文件在本机加密。密码无法找回，请分开保管。",
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
        }
        Button(
            onClick = {
                focus.clearFocus()
                if (importing) open.launch(arrayOf("*/*"))
                else create.launch("SDJUPocket-" + LocalDate.now() + ".sdjupocket")
            },
            enabled = valid && !state.busy,
            modifier = Modifier.fillMaxWidth().padding(16.dp),
        ) {
            BusyButtonText(state.busy, if (importing) "选择文件并合并" else "选择保存位置", "正在处理，请稍候…")
        }
        state.report?.let {
            Text(
                it, modifier = Modifier.padding(horizontal = 28.dp).resultEntrance(it),
                color = if (state.failed) MiuixTheme.colorScheme.error else MiuixTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun PasswordInput(label: String, value: TextFieldValue, enabled: Boolean, onChange: (TextFieldValue) -> Unit) {
    TextField(
        value = value,
        onValueChange = { if (it.text.length <= 128) onChange(it) },
        label = label,
        modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
        singleLine = true,
        useLabelAsPlaceholder = true,
        enabled = enabled,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
    )
}
