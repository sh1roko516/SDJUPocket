package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sh1roko.sdjupocket.ui.component.BusyButtonText
import com.sh1roko.sdjupocket.ui.component.PageContent
import com.sh1roko.sdjupocket.ui.component.SettingsReveal
import com.sh1roko.sdjupocket.ui.theme.pageBackgroundColor
import com.sh1roko.sdjupocket.ui.viewmodel.LoginViewModel
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 统一身份认证登录页（M1）：学号 + 密码 -> CAS 登录 -> mportal 会话。
 * 失败（密码错误 / 网络异常）会显示错误文案。
 */
@Composable
fun LoginScreen(
    onLoggedIn: (Long) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: LoginViewModel = viewModel(),
) {
    // Bind each action to the identity seen when the form was drawn, even before recomposition.
    val state = viewModel.uiState.collectAsState().value
    val generation = viewModel.generations.collectAsState().value
    val signedIn = remember(generation) { viewModel.signedIn() }
    val focus = LocalFocusManager.current
    val canLogin = !state.loading && state.username.isNotBlank() && state.password.isNotBlank()

    // 注意：TextFieldValue 必须保留 selection，否则每次输入后光标回到 0，字符会逆序插入
    var usernameField by remember { mutableStateOf(TextFieldValue(state.username)) }
    var passwordField by remember { mutableStateOf(TextFieldValue(state.password)) }

    LaunchedEffect(generation, state.completedGeneration) {
        val completed = state.completedGeneration
        if (viewModel.inputsChangedOwner(generation) || completed != null) {
            usernameField = TextFieldValue()
            passwordField = TextFieldValue()
            viewModel.resetInputs(generation, completed)
        }
        if (completed != null) onLoggedIn(completed)
    }

    Scaffold(
        modifier = modifier.fillMaxSize().imePadding(),
        containerColor = pageBackgroundColor(),
        topBar = { SmallTopAppBar(title = "口袋电机", color = pageBackgroundColor()) },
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
                Button(onClick = { onLoggedIn(generation) }, modifier = Modifier.fillMaxWidth()) {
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
                text = "使用学校统一身份认证账号登录",
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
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
                        viewModel.login(generation)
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
                    viewModel.login(generation)
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = canLogin,
            ) {
                BusyButtonText(state.loading, "登录", "登录中…")
            }
            Spacer(modifier = Modifier.height(18.dp))
            Text(
                text = "账号密码仅加密保存在本机（Android Keystore），用于会话过期时自动续期；退出登录即清除",
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
    }
}
