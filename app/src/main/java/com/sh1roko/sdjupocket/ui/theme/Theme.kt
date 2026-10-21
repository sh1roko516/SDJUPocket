package com.sh1roko.sdjupocket.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme

/**
 * Miuix 默认配色（蓝色系，#3482FF）。
 * lightColorScheme()/darkColorScheme() 的默认 primary 已是蓝色，这里保留显式常量方便后续统一改色。
 */
private val LightColors = lightColorScheme()
private val DarkColors = darkColorScheme()

/**
 * 全局主题包装。后续新增页面统一包在这层里即可拿到 MiuixTheme.colorScheme / textStyles。
 */
@Composable
fun SdjupocketTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MiuixTheme(
        colors = if (darkTheme) DarkColors else LightColors,
        content = content,
    )
}
