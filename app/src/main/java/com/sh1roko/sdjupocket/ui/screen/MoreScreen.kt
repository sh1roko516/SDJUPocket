package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.sh1roko.sdjupocket.di.ServiceLocator
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 更多页（M1）：当前账号 + 退出登录；设置/关于待补。 */
@Composable
fun MoreScreen(
    modifier: Modifier = Modifier,
    onLogout: () -> Unit = {},
) {
    val authRepository = ServiceLocator.authRepository
    Column(
        modifier = modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = authRepository.userName.ifEmpty { "未登录" },
            style = MiuixTheme.textStyles.title2,
            color = MiuixTheme.colorScheme.onBackground,
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = authRepository.loginName,
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        Spacer(modifier = Modifier.height(28.dp))
        Button(onClick = onLogout) {
            Text("退出登录")
        }
        Spacer(modifier = Modifier.height(20.dp))
        Text(
            text = "设置 / 关于 待补",
            style = MiuixTheme.textStyles.footnote2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
    }
}
