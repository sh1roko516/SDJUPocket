package com.sh1roko.sdjupocket.ui.screen.about

import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.SystemClock
import android.widget.Toast
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RadialGradientShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.core.net.toUri
import com.sh1roko.sdjupocket.BuildConfig
import com.sh1roko.sdjupocket.R
import com.sh1roko.sdjupocket.ui.component.AppCard
import com.sh1roko.sdjupocket.ui.component.InkScaffold
import com.sh1roko.sdjupocket.ui.component.PageContent
import com.sh1roko.sdjupocket.ui.component.SettingNavRow
import com.sh1roko.sdjupocket.ui.component.SettingsRowDivider
import com.sh1roko.sdjupocket.ui.component.resultEntrance
import com.sh1roko.sdjupocket.ui.theme.LocalIsDarkTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

private const val REPO_URL = "https://github.com/sh1roko516/SDJUPocket"
private const val TELEGRAM_CHANNEL = "SDJUPocketCI"
private const val TELEGRAM_GROUP = "SDJUPocketGroup"
private const val EASTER_EGG_TAPS = 7
private const val MAX_TAP_GAP_MILLIS = 1_500L

@Composable
fun AboutScreen(
    modifier: Modifier = Modifier,
    onBack: () -> Unit = {},
) {
    val context = LocalContext.current
    val version = "v${BuildConfig.VERSION_NAME}" + if (BuildConfig.DEBUG) " · Debug" else ""
    val isDark = LocalIsDarkTheme.current
    val colors = MiuixTheme.colorScheme
    val scope = rememberCoroutineScope()
    val logoTilt = remember { Animatable(0f) }
    var tapCount by remember { mutableIntStateOf(0) }
    var lastVersionTap by remember { mutableLongStateOf(0L) }
    var showEasterEgg by rememberSaveable { mutableStateOf(false) }
    var showLicense by rememberSaveable { mutableStateOf(false) }

    fun openLink(url: String) {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, "未找到可打开链接的应用", Toast.LENGTH_SHORT).show()
        }
    }

    InkScaffold(
        title = "关于",
        onBack = onBack,
        modifier = modifier,
        water = remember(isDark) { aboutGradient(isDark) },
    ) { insets ->
        PageContent(
            insets = insets,
            maxWidth = 540.dp,
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(top = 32.dp, bottom = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Image(
                    painter = painterResource(R.drawable.ic_launcher_foreground),
                    contentDescription = null,
                    modifier = Modifier.size(104.dp).resultEntrance(rise = 10.dp)
                        .graphicsLayer {
                            rotationZ = 7f * logoTilt.value
                            scaleX = 1f + 0.06f * kotlin.math.abs(logoTilt.value)
                            scaleY = scaleX
                        }
                        .clip(RoundedCornerShape(29.dp))
                        .background(colorResource(R.color.ic_launcher_background)),
                )
                Text(
                    stringResource(R.string.app_name),
                    style = MiuixTheme.textStyles.title1,
                    color = if (isDark) Color(0xFFFFC1CA) else Color(0xFF762438),
                    textAlign = TextAlign.Center,
                )
                Text(
                    version,
                    modifier = Modifier.clip(RoundedCornerShape(18.dp))
                        .clickable(role = Role.Button) {
                            val now = SystemClock.elapsedRealtime()
                            tapCount = if (now - lastVersionTap <= MAX_TAP_GAP_MILLIS) tapCount + 1 else 1
                            lastVersionTap = now
                            val direction = if (tapCount % 2 == 0) -1f else 1f
                            scope.launch {
                                logoTilt.animateTo(direction, tween(95))
                                logoTilt.animateTo(0f, tween(200))
                            }
                            if (tapCount == EASTER_EGG_TAPS) {
                                showEasterEgg = true
                                tapCount = 0
                            }
                        }
                        .semantics { contentDescription = "版本 $version" }
                        .heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 12.dp),
                    style = MiuixTheme.textStyles.body2,
                    color = colors.onSurfaceVariantSummary,
                )
            }
            AppCard(
                modifier = Modifier.fillMaxWidth(),
                insideMargin = PaddingValues(vertical = 4.dp),
            ) {
                SettingNavRow(title = "在 GitHub 查看源码", subtitle = "sh1roko516/SDJUPocket") { openLink(REPO_URL) }
                SettingsRowDivider()
                SettingNavRow(title = "Telegram CI 频道", subtitle = "@$TELEGRAM_CHANNEL") {
                    openLink("https://t.me/$TELEGRAM_CHANNEL")
                }
                SettingsRowDivider()
                SettingNavRow(title = "Telegram 交流群组", subtitle = "@$TELEGRAM_GROUP") {
                    openLink("https://t.me/$TELEGRAM_GROUP")
                }
                SettingsRowDivider()
                SettingNavRow(title = "开源许可", value = "MIT / Apache 2.0") { showLicense = true }
            }
            Text(
                "面向上海电机学院的非官方校园服务客户端\n数据以各校园服务为准",
                style = MiuixTheme.textStyles.footnote1,
                color = colors.onSurfaceVariantSummary,
                textAlign = TextAlign.Center,
            )
        }
    }
    if (showLicense) ProjectLicenseDialog(onDismiss = { showLicense = false })
    if (showEasterEgg) SchoolEmblemDialog(onDismiss = { showEasterEgg = false })
}

private fun aboutGradient(isDark: Boolean): DrawScope.() -> Unit {
    val base = if (isDark) listOf(Color(0xFF251D28), Color(0xFF1C212D))
    else listOf(Color(0xFFF9ECE4), Color(0xFFE9EEF8))
    val rose = if (isDark) Color(0xFF542D40) else Color(0xFFF5D1DB)
    val baseBrush = Brush.verticalGradient(base)
    val accent = listOf(rose, rose.copy(alpha = 0f))
    val accentBrush = object : ShaderBrush() {
        override fun createShader(size: Size) = RadialGradientShader(
            colors = accent,
            center = Offset(size.width * 0.16f, size.height * 0.36f),
            radius = size.maxDimension * 0.62f,
        )
    }
    return {
        drawRect(baseBrush)
        drawRect(accentBrush)
    }
}

@Composable
private fun ProjectLicenseDialog(onDismiss: () -> Unit) {
    val resources = LocalResources.current
    val license by produceState("正在读取开源许可…", resources, resources.configuration.locales) {
        value = withContext(Dispatchers.IO) {
            val project = resources.openRawResource(R.raw.project_license).bufferedReader().use { it.readText() }
            val miuix = resources.openRawResource(R.raw.miuix_license).bufferedReader().use { it.readText() }
            project + "\n\nMiuix navigation — Copyright 2026 compose-miuix-ui contributors\n" + miuix
        }
    }
    Dialog(onDismissRequest = onDismiss) {
        Card(modifier = Modifier.resultEntrance(), insideMargin = PaddingValues(20.dp)) {
            Text("开源许可", style = MiuixTheme.textStyles.title3)
            Text(
                license,
                modifier = Modifier.heightIn(max = 350.dp).verticalScroll(rememberScrollState()).padding(vertical = 14.dp),
                style = MiuixTheme.textStyles.footnote1,
            )
            Button(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) { Text("关闭") }
        }
    }
}
