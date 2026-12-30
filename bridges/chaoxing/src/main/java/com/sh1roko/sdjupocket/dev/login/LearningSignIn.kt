package com.sh1roko.sdjupocket.dev.login

import android.view.View
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import com.sh1roko.sdjupocket.ui.component.SettingsSection
import java.util.WeakHashMap
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.MiuixTheme

// During screen transitions two forms can temporarily share the same Compose host.
private class Privacy(val addedFlag: Boolean, val autofill: Int, var owners: Int = 0)
private val privacy = WeakHashMap<View, Privacy>()

@Composable
internal fun LearningSignIn(
    busy: Boolean,
    onSubmit: (String, String) -> Unit,
    onWeb: (List<String>) -> Unit,
) {
    val window = LocalActivity.current?.window
    val view = LocalView.current
    DisposableEffect(window, view) {
        val flag = WindowManager.LayoutParams.FLAG_SECURE
        val state = privacy.getOrPut(view) {
            val added = window != null && window.attributes.flags and flag == 0
            val autofill = view.importantForAutofill
            if (added) window.addFlags(flag)
            view.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            Privacy(added, autofill)
        }
        state.owners++
        onDispose {
            if (--state.owners == 0) {
                privacy.remove(view)
                view.importantForAutofill = state.autofill
                if (state.addedFlag) window?.clearFlags(flag)
            }
        }
    }

    // Neither the native fields nor the browser should restore a previous login on recreation.
    CompositionLocalProvider(LocalSaveableStateRegistry provides null) {
        var account by remember { mutableStateOf(TextFieldValue()) }
        var password by remember { mutableStateOf(TextFieldValue()) }
        var web by remember { mutableStateOf(false) }
        val focus = LocalFocusManager.current
        val enabled = !busy && !web
        val valid = account.text.isNotBlank() && password.text.isNotBlank()
        fun submit() {
            if (!enabled || account.text.isBlank() || password.text.isBlank()) return
            focus.clearFocus()
            onSubmit(account.text.trim(), password.text)
            password = TextFieldValue()
        }

        SettingsSection("账号密码登录") {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                TextField(
                    value = account, onValueChange = { account = it },
                    label = "手机号或超星号", useLabelAsPlaceholder = true,
                    modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = enabled,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Ascii, autoCorrectEnabled = false, imeAction = ImeAction.Next,
                    ),
                )
                TextField(
                    value = password, onValueChange = { password = it },
                    label = "学习通密码", useLabelAsPlaceholder = true,
                    modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = enabled,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password, autoCorrectEnabled = false, imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { submit() }),
                )
                LoginTerms()
                Button(modifier = Modifier.fillMaxWidth(), enabled = enabled && valid, onClick = ::submit) {
                    Text("登录并保存")
                }
            }
        }
        SettingsSection("扫码或验证码登录") {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    "网页登录成功后，本机只加密保存登录状态，清除原先保存的学习通密码。过期后需要重新登录。",
                    style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
                Button(
                    modifier = Modifier.fillMaxWidth(), enabled = enabled,
                    onClick = {
                        focus.clearFocus()
                        account = TextFieldValue()
                        password = TextFieldValue()
                        web = true
                    },
                ) { Text("使用网页登录") }
            }
        }
        if (web) {
            ManualSignIn(
                onCancel = { web = false },
                onVerify = { cookies ->
                    if (web && !busy) {
                        web = false
                        onWeb(cookies)
                    }
                },
            )
        }
    }
}

@Composable
private fun LoginTerms() {
    val links = TextLinkStyles(style = SpanStyle(color = MiuixTheme.colorScheme.primary))
    val base = "https://homewh.chaoxing.com/agree/"
    BasicText(
        text = buildAnnotatedString {
            append("官网验证成功后，账号和密码会加密保存在本机，用于登录过期时自动续登。点击登录即表示同意学习通")
            withLink(LinkAnnotation.Url(base + "privacyPolicy?appId=900001", links)) { append("《隐私政策》") }
            append("和")
            withLink(LinkAnnotation.Url(base + "userAgreement?appId=900001", links)) { append("《用户协议》") }
        },
        style = MiuixTheme.textStyles.footnote1.copy(color = MiuixTheme.colorScheme.onSurfaceVariantSummary),
    )
}
