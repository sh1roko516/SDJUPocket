package com.sh1roko.sdjupocket.ui.viewmodel

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.sh1roko.sdjupocket.data.remote.elec.ElecCredentialBus
import com.sh1roko.sdjupocket.data.runtime.ElectricityRenewalScheduler
import com.sh1roko.sdjupocket.data.runtime.ElectricityRuntimeBootstrap
import com.sh1roko.sdjupocket.data.runtime.RuntimeApkIdentity
import com.sh1roko.sdjupocket.data.runtime.RuntimeApkLayout
import com.sh1roko.sdjupocket.data.runtime.ImportedElectricityRuntime
import com.sh1roko.sdjupocket.data.runtime.LoginStatus
import com.sh1roko.sdjupocket.data.runtime.RuntimeResult
import com.sh1roko.sdjupocket.data.runtime.RuntimeApkImporter
import com.sh1roko.sdjupocket.di.ServiceLocator
import com.sh1roko.sdjupocket.school.SchoolServices
import com.sh1roko.sdjupocket.school.SchoolSources
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

data class ElectricityLoginState(
    val busy: Boolean = false,
    val qr: Bitmap? = null,
    val message: String = "",
    val expiresAt: Long = 0L,
    val connected: Boolean = false,
    val importing: Boolean = false,
    val clearing: Boolean = false,
    val scanned: Boolean = false,
    val failed: Boolean = false,
)

/** Account management is available independently of a user's individual feature switches. */
internal fun SchoolSources.Visit<*>.allowsWeChat(services: SchoolServices) =
    current() && source.id == services.school && services.weChat

class ElectricityLoginViewModel(application: Application) : AndroidViewModel(application) {
    private val session = ServiceLocator.sessionStore
    private val tokens by lazy { ServiceLocator.elecTokenStore }
    private val client by lazy { ServiceLocator.elecWxClient }
    private val mutableState = MutableStateFlow(ElectricityLoginState())
    val state = mutableState.asStateFlow()
    private var job: Job? = null
    @Volatile private var generation = 0L

    private fun SchoolSources.Visit<*>.available() = allowsWeChat(ServiceLocator.modules.current.services)

    internal suspend fun accountInfo(): WeChatAccountInfo {
        val visit = ServiceLocator.schoolChanges.value
        val generation = session.generation
        if (!visit.available()) throw CancellationException("当前学校暂不支持微信小程序登录")
        val info = withContext(Dispatchers.IO) {
            session.accounts.check(generation)
            visit.check()
            readAccountInfo()
        }
        session.accounts.check(generation)
        visit.check()
        return info
    }

    private fun readAccountInfo(): WeChatAccountInfo {
        val staging = ElectricityRuntimeBootstrap.activeApk(getApplication())?.parentFile?.parentFile
        val runtime = staging?.let {
            when (RuntimeApkLayout.readIdentity(it)) {
                RuntimeApkIdentity.BETA_110 -> "WeAppDev 1.1.0"
                RuntimeApkIdentity.BETA_202 -> "WeAppDev 2.0.2"
                RuntimeApkIdentity.STABLE_240 -> "WeAppDev 2.4.0"
                null -> if (RuntimeApkLayout.hasIsolatedSession(it)) null else "WeAppDev（旧版）"
            }
        }
        return WeChatAccountInfo(runtime, tokens.authorizedExpiresAt(session.loginName))
    }

    fun start(apk: Uri? = null) {
        val visit = ServiceLocator.schoolChanges.value
        if (mutableState.value.busy || !visit.available()) return
        val requestGeneration = ++generation
        val account = session.loginName
        val sessionGeneration = session.generation
        var tokenGeneration = tokens.generation()
        fun current() = visit.available() && generation == requestGeneration && session.generation == sessionGeneration &&
            session.loginName == account && tokens.generation() == tokenGeneration
        mutableState.value = ElectricityLoginState(
            busy = true,
            importing = apk != null,
            message = if (apk == null) "正在准备登录…" else "正在校验并导入安装包…",
        )
        job = viewModelScope.launch {
            val runtime = ImportedElectricityRuntime(getApplication())
            var challengeId: String? = null
            var completed = false
            ImportedElectricityRuntime.operations.lock()
            try {
                if (account.isBlank()) {
                    fail(requestGeneration, "请先登录校园账号")
                    return@launch
                }
                val preparation = prepareElectricityLogin(
                    runtime = runtime,
                    importApk = if (apk == null) null else ({
                        RuntimeApkImporter(getApplication()).import(apk, ::current) {
                            if (current()) {
                                tokens.clearAuthorizedToken()
                                ElecCredentialBus.notifyUpdated()
                                tokenGeneration = tokens.generation()
                                ElectricityRenewalScheduler.refresh(getApplication())
                            }
                        }
                    }),
                    current = ::current,
                    onStarting = {
                        mutableState.value = ElectricityLoginState(busy = true, message = "正在生成二维码…")
                    },
                )
                val challenge = when (preparation) {
                    is LoginPreparation.Ready -> preparation.challenge
                    is LoginPreparation.Failed -> {
                        fail(requestGeneration, preparation.message)
                        return@launch
                    }
                }
                challengeId = challenge.id
                val bitmap = withContext(Dispatchers.Default) {
                    runCatching {
                        val encoded = challenge.qrContent.substringAfter("base64,", challenge.qrContent)
                        val bytes = Base64.decode(encoded, Base64.DEFAULT)
                        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                        if (bounds.outWidth in 1..2048 && bounds.outHeight in 1..2048) {
                            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                        } else null
                    }.getOrNull()
                }
                if (bitmap == null) {
                    fail(requestGeneration, "二维码无法显示，请重试")
                    return@launch
                }
                if (!current()) {
                    fail(requestGeneration, "校园账号已变更，请重新登录")
                    return@launch
                }
                mutableState.value = ElectricityLoginState(true, bitmap, "请使用微信扫码并确认", challenge.expiresAtMillis)
                var scanned = false
                while (isActive && current() && System.currentTimeMillis() < challenge.expiresAtMillis) {
                    val remaining = challenge.expiresAtMillis - System.currentTimeMillis()
                    val result = withTimeoutOrNull(remaining) { runtime.pollLogin(challenge.id) } ?: break
                    if (!current() || System.currentTimeMillis() >= challenge.expiresAtMillis) break
                    when (result) {
                        is RuntimeResult.Failure -> {
                            fail(requestGeneration, if (scanned) {
                                "扫码后未取得小程序授权，旧版运行时可能已失效。可先在微信中查看用电。"
                            } else "登录状态查询失败，请检查网络后重试")
                            return@launch
                        }
                        is RuntimeResult.Success -> when (val status = result.value) {
                            is LoginStatus.Authorized -> {
                                mutableState.update { ElectricityLoginState(busy = true, message = "正在验证校园账号…") }
                                val valid = withContext(Dispatchers.IO) {
                                    if (!current()) return@withContext false
                                    val auth = client.exchangeCode(status.code)
                                    current() && client.accountStudentNo(auth.token) == account && current() &&
                                        session.accounts.commit(sessionGeneration) {
                                            visit.commit {
                                                generation == requestGeneration &&
                                                    tokens.saveAuthorizedToken(auth.token, auth.expiresAtMillis, account, tokenGeneration)
                                            }
                                        }
                                }
                                if (!current()) {
                                    fail(requestGeneration, "校园账号已变更，请重新登录")
                                    return@launch
                                }
                                if (valid) {
                                    completed = true
                                    ElecCredentialBus.notifyUpdated()
                                    ElectricityRenewalScheduler.refresh(getApplication())
                                    mutableState.value = ElectricityLoginState(message = "登录成功", connected = true)
                                }
                                else fail(requestGeneration, "校园账号不匹配或登录已失效，请重试")
                                return@launch
                            }
                            LoginStatus.Expired, LoginStatus.Cancelled -> {
                                fail(requestGeneration, "二维码已过期或取消，请重新登录")
                                return@launch
                            }
                            LoginStatus.Scanned -> {
                                scanned = true
                                mutableState.update { it.copy(scanned = true, qr = null, message = "已扫码，请在微信中确认") }
                            }
                            LoginStatus.Waiting -> Unit
                        }
                    }
                    delay(minOf(2_000L, challenge.expiresAtMillis - System.currentTimeMillis()))
                }
                fail(requestGeneration, if (current()) "二维码已过期，请重新登录" else "校园账号已变更，请重新登录")
            } catch (e: CancellationException) {
                if (generation == requestGeneration) mutableState.value = ElectricityLoginState()
                throw e
            } catch (_: Exception) {
                fail(requestGeneration, "登录失败，请检查网络并重试")
            } finally {
                try {
                    if (!completed && challengeId != null) withContext(NonCancellable + Dispatchers.IO) {
                        runCatching { runtime.cancelLogin(challengeId) }
                    }
                } finally {
                    runtime.close()
                    ImportedElectricityRuntime.operations.unlock()
                }
            }
        }
    }

    fun acknowledgeLogin() {
        mutableState.value = mutableState.value.copy(connected = false)
    }

    fun leavePage() {
        if (mutableState.value.clearing) return
        cancel()
        mutableState.value = ElectricityLoginState()
    }

    fun cancel() {
        if (mutableState.value.clearing) return
        val wasRunning = mutableState.value.busy
        generation++
        job?.cancel()
        job = null
        if (wasRunning) mutableState.value = ElectricityLoginState(
            message = if (mutableState.value.importing) "导入已取消" else "登录已取消",
        )
    }

    fun clearLogin(removeRuntime: Boolean) {
        val visit = ServiceLocator.schoolChanges.value
        val sessionGeneration = session.generation
        if (mutableState.value.busy || !visit.available()) return
        cancel()
        mutableState.value = ElectricityLoginState(busy = true, clearing = true, message = "正在清除…")
        job = viewModelScope.launch {
            val cleared = ImportedElectricityRuntime.operations.withLock {
                if (!visit.available() || session.generation != sessionGeneration) {
                    mutableState.value = ElectricityLoginState()
                    return@launch
                }
                val success = runCatching {
                    if (removeRuntime) RuntimeApkImporter(getApplication()).remove()
                    else {
                        ImportedElectricityRuntime(getApplication()).clearSession()
                        true
                    }
                }.getOrDefault(false)
                if (success) {
                    tokens.clearAuthorizedToken()
                    ElecCredentialBus.notifyUpdated()
                }
                ElectricityRenewalScheduler.refresh(getApplication())
                success
            }
            if (!visit.current() || session.generation != sessionGeneration) {
                mutableState.value = ElectricityLoginState()
                return@launch
            }
            mutableState.value = ElectricityLoginState(
                failed = !cleared,
                message = when {
                    !cleared -> "清除失败，请重试"
                    removeRuntime -> "已移除运行时和小程序登录状态"
                    else -> "已退出小程序登录"
                },
            )
        }
    }

    private fun fail(requestGeneration: Long, message: String) {
        if (generation == requestGeneration) mutableState.value = ElectricityLoginState(message = message, failed = true)
    }

    override fun onCleared() {
        cancel()
    }
}
