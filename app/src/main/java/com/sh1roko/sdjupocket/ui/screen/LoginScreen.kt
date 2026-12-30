package com.sh1roko.sdjupocket.ui.screen

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sh1roko.sdjupocket.ui.component.BusyButtonText
import com.sh1roko.sdjupocket.ui.component.InkScaffold
import com.sh1roko.sdjupocket.ui.component.PageContent
import com.sh1roko.sdjupocket.ui.component.SettingsReveal
import com.sh1roko.sdjupocket.ui.viewmodel.LoginViewModel
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 统一身份认证登录页（M1）：学号 + 密码 -> CAS 登录 -> mportal 会话。
 * 失败（密码错误 / 网络异常）会显示错误文案。
 */
@Composable
internal fun LoginScreen(
    onLoggedIn: (generation: Long, freshLogin: Boolean) -> Unit,
    publish: (Long) -> Unit,
    onBack: () -> Unit,
    restoring: Boolean,
    modifier: Modifier = Modifier,
    viewModel: LoginViewModel = viewModel(),
) {
    // Bind each action to the identity seen when the form was drawn, even before recomposition.
    val state = viewModel.uiState.collectAsState().value
    val generation = viewModel.generations.collectAsState().value
    val signedIn = remember(generation) { viewModel.signedIn() }
    val focus = LocalFocusManager.current
    val canLogin = !state.loading && state.completedGeneration == null && !signedIn &&
        state.username.isNotBlank() && state.password.isNotBlank()

    // 注意：TextFieldValue 必须保留 selection，否则每次输入后光标回到 0，字符会逆序插入
    var usernameField by remember { mutableStateOf(TextFieldValue(state.username)) }
    var passwordField by remember { mutableStateOf(TextFieldValue(state.password)) }

    // The login request belongs to the ViewModel. Never leave the form with an active
    // request that could admit a different account after returning to local mode.
    val back = {
        val latest = viewModel.uiState.value
        if (!latest.loading && latest.completedGeneration == null) {
            focus.clearFocus()
            usernameField = TextFieldValue()
            passwordField = TextFieldValue()
            viewModel.resetInputs(viewModel.generations.value, null)
            onBack()
        }
    }
    BackHandler(onBack = back)

    LaunchedEffect(generation, state.completedGeneration) {
        val completed = state.completedGeneration
        if (viewModel.inputsChangedOwner(generation) || completed != null) {
            usernameField = TextFieldValue()
            passwordField = TextFieldValue()
            viewModel.resetInputs(generation, completed)
        }
        if (completed != null) onLoggedIn(completed, true)
    }

    InkScaffold(
        title = if (restoring) "从备份恢复" else "校园账号登录",
        onBack = back,
        modifier = modifier.imePadding(),
    ) { innerPadding ->
        PageContent(
            insets = innerPadding,
            maxWidth = 440.dp,
            alignment = Alignment.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (signedIn && !state.loading && state.completedGeneration == null) {
                Text("校园账号已在其他窗口登录", style = MiuixTheme.textStyles.title3)
                Spacer(modifier = Modifier.height(20.dp))
                Button(onClick = { onLoggedIn(generation, false) }, modifier = Modifier.fillMaxWidth()) {
                    Text("继续使用当前账号")
                }
                return@PageContent
            }
            Text(
                text = "统一身份认证",
                style = MiuixTheme.textStyles.title2,
                color = MiuixTheme.colorScheme.onBackground,
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = if (restoring) "请登录创建备份的校园账号，再选择文件并确认导入"
                    else "使用学校统一身份认证账号登录",
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(28.dp))

            TextField(
                value = usernameField,
                onValueChange = {
                    usernameField = it
                    viewModel.onUsernameChange(it.text)
                },
                modifier = Modifier.fillMaxWidth(),
                label = "学号",
                useLabelAsPlaceholder = true,
                singleLine = true,
                enabled = !state.loading,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
                keyboardActions = KeyboardActions(onNext = { focus.moveFocus(FocusDirection.Down) }),
            )
            Spacer(modifier = Modifier.height(14.dp))
            TextField(
                value = passwordField,
                onValueChange = {
                    passwordField = it
                    viewModel.onPasswordChange(it.text)
                },
                modifier = Modifier.fillMaxWidth(),
                label = "密码",
                useLabelAsPlaceholder = true,
                singleLine = true,
                enabled = !state.loading,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = {
                    if (canLogin) {
                        focus.clearFocus()
                        viewModel.login(generation, publish)
                    }
                }),
            )

            SettingsReveal(state.error != null) {
                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = state.error.orEmpty(),
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.error,
                )
            }

            Spacer(modifier = Modifier.height(26.dp))
            Button(
                onClick = {
                    focus.clearFocus()
                    viewModel.login(generation, publish)
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = canLogin,
                colors = ButtonDefaults.buttonColorsPrimary(),
            ) {
                BusyButtonText(state.loading, "登录", "登录中…")
            }
            Spacer(modifier = Modifier.height(18.dp))
            Text(
                text = "账号密码仅在本机加密保存，用于会话到期后自动续期。退出登录时清除。",
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
    }
}
