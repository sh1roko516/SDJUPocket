package com.sh1roko.sdjupocket.ui.screen.study

import android.annotation.SuppressLint
import android.net.Uri
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import com.sh1roko.sdjupocket.data.remote.study.StudyWebClient
import com.sh1roko.sdjupocket.ui.component.AnimatedDetailPage
import com.sh1roko.sdjupocket.ui.component.BackAction
import com.sh1roko.sdjupocket.ui.component.SettingActionRow
import com.sh1roko.sdjupocket.ui.component.SettingsRowDivider
import com.sh1roko.sdjupocket.ui.component.SettingsSection
import com.sh1roko.sdjupocket.ui.component.SubPageScaffold
import com.sh1roko.sdjupocket.ui.component.TopBarAction
import com.sh1roko.sdjupocket.ui.theme.pageBackgroundColor
import com.sh1roko.sdjupocket.ui.viewmodel.StudyViewModel
import org.json.JSONObject
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Text

@Composable
internal fun StudyAccountScreen(
    onBack: () -> Unit,
    viewModel: StudyViewModel,
    modifier: Modifier = Modifier,
    active: Boolean = true,
) {
    val state by viewModel.state.collectAsState()
    BackHandler(enabled = active && state.signingIn) { viewModel.cancelSignIn() }
    AnimatedDetailPage(
        target = state.signingIn,
        isDetail = { it },
        label = "study sign-in",
        modifier = modifier,
    ) { showingSignIn ->
        if (showingSignIn) {
            StudySignIn(
                busy = state.accountBusy,
                validationMessage = state.accountMessage,
                onCancel = viewModel::cancelSignIn,
                onVerify = { viewModel.verifySignIn(onBack) },
                modifier = Modifier,
            )
            return@AnimatedDetailPage
        }
        SubPageScaffold(title = "学习通账号", onBack = onBack) {
            SettingsSection("学习通") {
                Text(
                    state.accountMessage ?: when {
                        state.accountBusy -> "正在处理账号…"
                        state.connected -> "已连接学习通"
                        else -> "登录后同步该学习通账号的作业和考试。"
                    },
                    modifier = Modifier.padding(16.dp),
                )
                if (!state.accountBusy) {
                    SettingsRowDivider()
                    SettingActionRow(
                        title = if (state.connected) "切换学习通账号" else "登录学习通",
                        trailingText = "打开网页登录",
                        onClick = viewModel::startSignIn,
                    )
                    if (state.connected) {
                        SettingsRowDivider()
                        SettingActionRow(title = "退出学习通", onClick = viewModel::signOut)
                    }
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun StudySignIn(
    busy: Boolean,
    validationMessage: String?,
    onCancel: () -> Unit,
    onVerify: () -> Unit,
    modifier: Modifier,
) {
    var pageError by remember { mutableStateOf(false) }
    var browser by remember { mutableStateOf<WebView?>(null) }
    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = pageBackgroundColor(),
        topBar = {
            SmallTopAppBar(
                title = "学习通登录",
                color = pageBackgroundColor(),
                navigationIcon = { BackAction(onCancel) },
                actions = {
                    TopBarAction(if (busy) "验证中" else "验证登录", enabled = !busy, onClick = onVerify)
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).imePadding()) {
            if (pageError || validationMessage != null) {
                StudyNotice(if (pageError) "学习通登录页加载失败，请重试" else validationMessage.orEmpty()) {
                    if (pageError) {
                        TopBarAction("重新加载") { browser?.loadUrl(StudyWebClient.PORTAL) }
                    }
                }
            }
            AndroidView(
                modifier = Modifier.weight(1f).fillMaxSize(),
                factory = { context ->
                    WebView(context).apply {
                        browser = this
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                        settings.useWideViewPort = true
                        settings.loadWithOverviewMode = true
                        settings.builtInZoomControls = true
                        settings.displayZoomControls = false
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                                request.isForMainFrame && !request.url.isChaoxingPage()

                            override fun onPageFinished(view: WebView, url: String) {
                                val uri = url.toUri()
                                if (!uri.isChaoxingPage()) return
                                if (uri.host == "passport2.chaoxing.com" && uri.path == "/login") {
                                    view.makeLoginScrollable()
                                }
                                if ((uri.host == "i.mooc.chaoxing.com" && uri.path == "/space/index") ||
                                    (uri.host == "i.chaoxing.com" && uri.path == "/base")) {
                                    onVerify()
                                }
                            }

                            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                                if (request.isForMainFrame) pageError = true
                            }

                            override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                                pageError = false
                            }
                        }
                        loadUrl(StudyWebClient.PORTAL)
                    }
                },
                onRelease = {
                    browser = null
                    it.stopLoading()
                    it.destroy()
                },
            )
        }
    }
}

// The official page centers a fixed-height card with a transform, so a short viewport clips its top.
private fun WebView.makeLoginScrollable() {
    val css = """
        .lg-container { height: auto !important; min-height: 100%; display: flow-root; }
        .lg-container .main {
            position: relative !important; inset: auto !important; transform: none !important;
            width: calc(100% - 32px); margin: 20px auto !important;
        }
        .lg-container .default-login-min { max-width: 540px; }
        .lg-container .default-login, .lg-container .lg-notice { max-width: 100%; }
        .lg-container .lg-notice, .lg-container .filingBox { position: static !important; }
        @media (max-width: 940px) {
            .lg-container .main { max-width: 540px; }
            .lg-container .default-login { width: 100%; height: auto; }
            .lg-container .default-login .left, .lg-container .main-def-w {
                width: 100%; height: auto; float: none; padding: 28px clamp(16px, 6vw, 44px);
            }
            .lg-container .default-login .right {
                position: static; width: 100%; height: auto; padding: 20px 16px;
                border-left: 0; border-top: 1px solid #f2f2f2;
            }
            .lg-container .default-login .ecode-box { width: fit-content; margin-inline: auto; }
            .lg-container .default-login .right .tip { margin-bottom: 0; }
        }
    """.trimIndent()
    evaluateJavascript(
        """
        (() => {
            if (location.origin !== 'https://passport2.chaoxing.com' || location.pathname !== '/login') return;
            if (document.getElementById('sdju-login-layout')) return;
            const viewport = document.querySelector('meta[name="viewport"]') || document.createElement('meta');
            viewport.name = 'viewport';
            viewport.content = 'width=device-width, initial-scale=1';
            if (!viewport.isConnected) document.head.appendChild(viewport);
            const style = document.createElement('style');
            style.id = 'sdju-login-layout';
            style.textContent = ${JSONObject.quote(css)};
            document.head.appendChild(style);
        })();
        """.trimIndent(),
        null,
    )
}

private fun Uri.isChaoxingPage(): Boolean {
    val domain = host.orEmpty()
    return scheme == "https" && (port == -1 || port == 443) &&
        (domain == "chaoxing.com" || domain.endsWith(".chaoxing.com"))
}
