package com.sh1roko.sdjupocket.dev

import android.view.View
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.sh1roko.sdjupocket.ui.component.*
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField

@Composable
internal fun CampusSignIn(state: ShellState, model: ShellModel, school: SchoolState) {
    val updated = state.academicUpdate != null && state.academicUpdate == state.inventory?.revision
    var academic by remember(school.sessionId) { mutableStateOf(false) }
    var editing by remember(school.sessionId, state.academicUpdate) { mutableStateOf(false) }
    var leaving by remember(school.sessionId) { mutableStateOf(false) }
    fun toggle(web: Boolean) {
        if (state.busy || model.ui.value !== state) return
        leaving = false
        editing = !editing || academic != web
        academic = web
    }
    SettingsSection("上海电机学院 · 教务系统") {
        if (school.campus) {
            SettingValueRow("校园账号", "已登录")
            SettingsRowDivider()
            SettingActionRow(if (editing && academic) "收起教务网页登录" else "连接考试与成绩",
                { toggle(true) }, trailingText = if (updated) "连接已更新" else "教务网页")
            SettingsRowDivider()
        }
        val label = if (school.campus) "重新登录或切换账号" else "登录校园账号"
        SettingActionRow(if (editing && !academic) "收起登录" else label, { toggle(false) })
        // Only one owner of secure-window and autofill flags, including during the exit animation.
        SettingsReveal(editing) {
            PrivateFields {
                key(academic) {
                    if (academic) SettingsRow("请使用同一校园账号", subtitle =
                        "首次查询或教务网页登录过期时需要连接。仅在本机加密保存会话与查询缓存，密码用后即弃。保留课表登录和已有授权。")
                    else SettingsRow("通过学校统一认证登录", subtitle =
                        "密码仅用于本次登录，宿主在本机加密保存教务会话和学期课表。登录成功后需重新授权并重新连接考试与成绩。插件可保存查询结果，无法读取凭据。")
                    CampusFields(state, model, academic, editing)
                }
            }
            if (state.syncing) SettingActionRow("取消登录", model::stopSync)
        }
        if (school.campus) {
            SettingsRowDivider()
            SettingActionRow("退出校园账号", {
                if (!state.busy) {
                    editing = false
                    leaving = !leaving
                }
            }, danger = true)
            SettingsReveal(leaving) {
                SettingsRow("退出后清除登录凭据和学校授权", subtitle = "本机课表、规则和考试成绩缓存将保留，仅原账号重新登录后可用。")
                SettingActionRow("确认退出", {
                    if (!state.busy && leaving && state === model.ui.value) model.useAccount(null)
                }, danger = true)
                SettingActionRow("取消", { leaving = false })
            }
        }
    }
}

@Composable
internal fun PrivateFields(content: @Composable () -> Unit) {
    val window = LocalActivity.current?.window
    val view = LocalView.current
    DisposableEffect(window, view) {
        val flag = WindowManager.LayoutParams.FLAG_SECURE
        val added = window != null && window.attributes.flags and flag == 0
        val autofill = view.importantForAutofill
        if (added) window.addFlags(flag)
        view.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        onDispose {
            view.importantForAutofill = autofill
            if (added) window.clearFlags(flag)
        }
    }
    CompositionLocalProvider(LocalSaveableStateRegistry provides null, content = content)
}

@Composable
private fun CampusFields(state: ShellState, model: ShellModel, academic: Boolean, editing: Boolean) {
    var account by remember { mutableStateOf(TextFieldValue()) }
    var password by remember { mutableStateOf(TextFieldValue()) }
    val focus = LocalFocusManager.current
    val valid = editing && !state.busy && account.text.isNotBlank() && password.text.isNotBlank()
    fun submit() {
        if (!valid || model.ui.value !== state) return
        focus.clearFocus()
        model.loginCampus(state, account.text.trim(), password.text, academic)
        password = TextFieldValue()
    }
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        TextField(
            value = account, onValueChange = { if (it.text.length <= 80) account = it },
            label = "学号", useLabelAsPlaceholder = true,
            modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !state.busy,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Ascii, autoCorrectEnabled = false, imeAction = ImeAction.Next,
            ),
        )
        TextField(
            value = password, onValueChange = { if (it.text.length <= 256) password = it },
            label = "统一认证密码", useLabelAsPlaceholder = true,
            modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !state.busy,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Password, autoCorrectEnabled = false, imeAction = ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(onDone = { submit() }),
        )
        Button(modifier = Modifier.fillMaxWidth(), enabled = valid, onClick = ::submit) {
            Text(if (state.syncing) "正在登录" else if (academic) "连接教务网页" else "登录教务系统")
        }
    }
}
