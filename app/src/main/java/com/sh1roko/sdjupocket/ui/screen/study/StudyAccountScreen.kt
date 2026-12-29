package com.sh1roko.sdjupocket.ui.screen.study

import android.annotation.SuppressLint
import android.view.View
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.sh1roko.sdjupocket.data.remote.USER_AGENT
import com.sh1roko.sdjupocket.data.remote.study.StudyLoginPage
import com.sh1roko.sdjupocket.data.remote.study.StudyLoginPage.Kind
import com.sh1roko.sdjupocket.core.common.webViewComponentOrNull
import com.sh1roko.sdjupocket.ui.component.AnimatedDetailPage
import com.sh1roko.sdjupocket.ui.component.BusyButtonText
import com.sh1roko.sdjupocket.ui.component.InkScaffold
import com.sh1roko.sdjupocket.ui.component.SecureWindow
import com.sh1roko.sdjupocket.ui.component.SettingActionRow
import com.sh1roko.sdjupocket.ui.component.SettingsReveal
import com.sh1roko.sdjupocket.ui.component.SettingsRowDivider
import com.sh1roko.sdjupocket.ui.component.SettingsSection
import com.sh1roko.sdjupocket.ui.component.SubPageScaffold
import com.sh1roko.sdjupocket.ui.component.TopBarAction
import com.sh1roko.sdjupocket.ui.component.busyShine
import com.sh1roko.sdjupocket.ui.component.confirmAction
import com.sh1roko.sdjupocket.ui.viewmodel.STUDY_WEBVIEW_UNAVAILABLE
import com.sh1roko.sdjupocket.ui.viewmodel.StudyUiState
import com.sh1roko.sdjupocket.ui.viewmodel.StudyViewModel
import org.json.JSONObject
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.sh1roko.sdjupocket.modules.currentStudyState

@Composable
internal fun StudyAccountScreen(
    onBack: () -> Unit,
    viewModel: StudyViewModel,
    modifier: Modifier = Modifier,
    active: Boolean = true,
) = key(viewModel) {
    SecureWindow()
    if (active) {
        DisposableEffect(viewModel) {
            onDispose { viewModel.cancelSignIn() }
        }
    }
    val state = viewModel.currentStudyState()
    AnimatedDetailPage(
        target = state.signingIn,
        isDetail = { it },
        label = "study sign-in",
        previousPage = { false },
        active = active,
        onBack = viewModel::cancelSignIn,
        modifier = modifier,
    ) { showingSignIn ->
        if (showingSignIn) {
            StudySignIn(
                busy = state.accountBusy,
                ready = state.browserReady,
                validationMessage = state.accountMessage,
                onCancel = viewModel::cancelSignIn,
                onVerify = { viewModel.verifySignIn(onBack) },
                onBrowserOpened = viewModel::browserOpened,
                onBrowserClosed = viewModel::browserClosed,
                modifier = Modifier,
            )
            return@AnimatedDetailPage
        }
        // Revoke pending confirmations and unsaved input on relink. The WebView above keeps
        // its lease when opening a legacy session advances the revision during preparation.
        key(state.bindingRevision) {
            StudyAccountForm(viewModel, state, onBack)
        }
    }
}

@Composable
private fun StudyAccountForm(viewModel: StudyViewModel, state: StudyUiState, onBack: () -> Unit) {
    val expected = state.bindingRevision
    val openWeb = { viewModel.startSignIn(expected) }
    val focus = LocalFocusManager.current
    var account by remember { mutableStateOf(TextFieldValue()) }
    var password by remember { mutableStateOf(TextFieldValue()) }
    SubPageScaffold(title = "学习通账号", onBack = onBack, modifier = Modifier.imePadding()) {
        SettingsSection("账号密码登录") {
            Column(Modifier.animateContentSize().padding(16.dp)) {
                Text(
                    state.accountMessage ?: when {
                        state.accountBusy -> "正在处理账号…"
                        state.connected && state.savedPassword -> "已开启自动登录。可在下方切换账号或更新密码。"
                        state.connected -> "已通过网页登录。使用账号密码登录后可自动续期。"
                        else -> "登录后可同步作业和考试。"
                    },
                    modifier = Modifier.padding(bottom = 12.dp).busyShine(state.accountBusy),
                )
                TextField(
                    value = account,
                    onValueChange = { account = it },
                    label = "手机号或超星号",
                    modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                    singleLine = true,
                    useLabelAsPlaceholder = true,
                    enabled = !state.accountBusy,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                )
                TextField(
                    value = password,
                    onValueChange = { password = it },
                    label = "学习通密码",
                    modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                    singleLine = true,
                    useLabelAsPlaceholder = true,
                    enabled = !state.accountBusy,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                )
                Text(
                    "账号密码经学习通官网验证后会在本机加密保存，登录过期时自动重登。",
                    style = MiuixTheme.textStyles.footnote1,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
                StudyTerms()
                Button(
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !state.accountBusy && account.text.isNotBlank() && password.text.isNotBlank(),
                    onClick = {
                        focus.clearFocus()
                        viewModel.signIn(expected, account.text, password.text)
                        password = TextFieldValue()
                    },
                ) { BusyButtonText(state.accountBusy, "登录并保存", "处理中…") }
            }
        }
        SettingsReveal(!state.accountBusy) {
            SettingsSection("其他操作") {
                SettingActionRow(
                    title = "使用网页登录",
                    trailingText = "扫码或验证码",
                    onClick = if (state.connected || state.savedPassword) confirmAction(
                        "切换为网页登录？",
                        if (state.savedPassword) "网页登录成功后将移除已保存的学习通密码，并停止自动登录。"
                        else if (viewModel.usesLegacyWebSession) "将先退出旧版网页登录，取消后也需要重新登录。"
                        else "请在网页中登录要使用的学习通账号。验证通过后将切换账号。",
                        "继续", openWeb,
                    ) else openWeb,
                )
                SettingsReveal(state.connected || state.savedPassword) {
                    SettingsRowDivider()
                    SettingActionRow(
                        title = "退出学习通账号", danger = true, trailingText = "退出",
                        onClick = confirmAction(
                            "退出学习通账号？",
                            if (state.savedPassword) "将清除本机保存的学习通密码和登录状态，并停止自动登录。"
                            else "将清除本机的学习通登录状态，查看作业和考试需要重新登录。",
                            "退出",
                        ) {
                            account = TextFieldValue()
                            password = TextFieldValue()
                            viewModel.signOut(expected)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun StudyTerms() {
    val links = TextLinkStyles(style = SpanStyle(color = MiuixTheme.colorScheme.primary))
    val base = "https://homewh.chaoxing.com/agree/"
    BasicText(
        text = buildAnnotatedString {
            append("点击登录即表示同意学习通")
            withLink(LinkAnnotation.Url(base + "privacyPolicy?appId=900001", links)) { append("《隐私政策》") }
            append("和")
            withLink(LinkAnnotation.Url(base + "userAgreement?appId=900001", links)) { append("《用户协议》") }
        },
        style = MiuixTheme.textStyles.footnote1.copy(color = MiuixTheme.colorScheme.onSurfaceVariantSummary),
        modifier = Modifier.padding(bottom = 12.dp),
    )
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun StudySignIn(
    busy: Boolean,
    ready: Boolean,
    validationMessage: String?,
    onCancel: () -> Unit,
    onVerify: () -> Unit,
    onBrowserOpened: () -> Unit,
    onBrowserClosed: () -> Unit,
    modifier: Modifier,
) {
    var pageError by remember { mutableStateOf(false) }
    var rendererGone by remember { mutableStateOf(false) }
    var unavailable by remember { mutableStateOf(false) }
    var browser by remember { mutableStateOf<WebView?>(null) }
    LaunchedEffect(browser, ready, rendererGone) {
        if (ready && !rendererGone) browser?.loadUrl(StudyLoginPage.URL)
    }
    InkScaffold(
        title = "学习通登录",
        onBack = onCancel,
        modifier = modifier,
        actions = {
            if (ready && !unavailable && !rendererGone) {
                TopBarAction(if (busy) "验证中" else "验证登录", busy = busy, onClick = onVerify)
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).imePadding()) {
            if (unavailable) {
                StudyNotice(STUDY_WEBVIEW_UNAVAILABLE) {
                    TopBarAction("重试") { unavailable = false }
                }
                return@Column
            }
            if (pageError || validationMessage != null) {
                StudyNotice(if (pageError) "学习通登录页加载失败，请重试" else validationMessage.orEmpty()) {
                    if (pageError) {
                        TopBarAction("重新加载") {
                            pageError = false
                            if (rendererGone) rendererGone = false else browser?.loadUrl(StudyLoginPage.URL)
                        }
                    }
                }
            }
            if (rendererGone) return@Column
            AndroidView(
                modifier = Modifier.weight(1f).fillMaxSize(),
                factory = { context ->
                    val web = webViewComponentOrNull { WebView(context) }
                    if (web == null) {
                        unavailable = true
                        return@AndroidView View(context)
                    }
                    web.apply {
                        browser = this
                        // The mobile form sizes itself in physical pixels on high-density WebViews.
                        settings.userAgentString = USER_AGENT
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
                                request.isForMainFrame && StudyLoginPage.identify(request.url.toString()) == Kind.BLOCKED

                            override fun onPageFinished(view: WebView, url: String) {
                                if (view !== browser || pageError) return
                                when (StudyLoginPage.identify(url)) {
                                    Kind.FORM -> view.makeLoginScrollable()
                                    Kind.PORTAL -> if (StudyLoginPage.identify(view.url) == Kind.PORTAL) onVerify()
                                    else -> Unit
                                }
                            }

                            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                                if (view === browser && request.isForMainFrame) pageError = true
                            }

                            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, errorResponse: WebResourceResponse) {
                                if (view === browser && request.isForMainFrame) pageError = true
                            }

                            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                                if (view === browser) {
                                    rendererGone = true
                                    pageError = true
                                }
                                return true
                            }

                            override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                                if (view === browser && !rendererGone) pageError = false
                            }
                        }
                        onBrowserOpened()
                    }
                },
                onRelease = {
                    if (it !is WebView) return@AndroidView
                    browser = null
                    if (!rendererGone) it.stopLoading()
                    it.destroy()
                    onBrowserClosed()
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
            position: relative !important; transform: none !important;
            top: auto !important; right: auto !important; bottom: auto !important; left: auto !important;
            width: calc(100% - 32px); margin: 20px auto !important;
        }
        .lg-container .default-login-min { max-width: 540px; }
        .lg-container .default-login, .lg-container .lg-notice { max-width: 100%; }
        .lg-container .lg-notice, .lg-container .filingBox { position: static !important; }
        @media (max-width: 940px) {
            .lg-container .main { max-width: 540px; }
            .lg-container .default-login { width: 100%; height: auto; }
            .lg-container .default-login .left, .lg-container .main-def-w {
                width: 100%; height: auto; float: none;
                padding: 28px 16px; padding-inline: clamp(16px, 6vw, 44px);
            }
            .lg-container .main form, .lg-container .main .lg-item, .lg-container .main .btns-box,
            .lg-container .main input, .lg-container .main .err-txt, .lg-container .main .btn-big-blue {
                box-sizing: border-box; max-width: 100%;
            }
            .lg-container .main .item-tel .ipt-focus { width: calc(100% - 112px); padding: 0 12px; }
            .lg-container .main .tipsCon { min-width: 0; width: 200px; max-width: calc(100vw - 156px); }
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
            if (window !== top || location.origin !== '${StudyLoginPage.ORIGIN}' || location.pathname !== '/login') return;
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
