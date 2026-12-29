package com.sh1roko.sdjupocket.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sh1roko.sdjupocket.contracts.study.StudyAssignment
import com.sh1roko.sdjupocket.contracts.study.StudyExam
import com.sh1roko.sdjupocket.contracts.study.StudyPageChangedException
import com.sh1roko.sdjupocket.contracts.study.StudyProgress
import com.sh1roko.sdjupocket.contracts.study.StudyRefresh
import com.sh1roko.sdjupocket.contracts.study.StudyRenewal
import com.sh1roko.sdjupocket.contracts.study.StudySignInRequired
import com.sh1roko.sdjupocket.data.local.StudyCredentials
import com.sh1roko.sdjupocket.data.remote.defaultCookiesOrNull
import com.sh1roko.sdjupocket.data.remote.study.StudyBrowserUnsupported
import com.sh1roko.sdjupocket.data.remote.study.StudyInteractionRequired
import com.sh1roko.sdjupocket.data.remote.study.StudyWebClient
import com.sh1roko.sdjupocket.data.session.StudyAccountAccess
import com.sh1roko.sdjupocket.data.session.StudyReadPermit
import com.sh1roko.sdjupocket.data.session.launchFor
import com.sh1roko.sdjupocket.di.ServiceLocator
import com.sh1roko.sdjupocket.modules.Builtin
import java.time.Instant
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield

private const val VERIFY_STUDY_LOGIN = "请核对账号和密码。如需验证码或二次验证，请使用网页登录"

internal const val STUDY_WEBVIEW_UNAVAILABLE = "系统 WebView 无法启动，请启用或更新后重试"

private fun studyBrowserHint() = if (defaultCookiesOrNull() == null) {
    STUDY_WEBVIEW_UNAVAILABLE
} else {
    "此设备无法隔离密码登录，请使用网页登录或更新系统 WebView"
}

data class StudyUiState(
    val connected: Boolean = false,
    val savedPassword: Boolean = false,
    val refreshing: Boolean = false,
    val signingIn: Boolean = false,
    val browserReady: Boolean = false,
    val accountBusy: Boolean = false,
    val accountMessage: String? = null,
    val assignments: List<StudyAssignment>? = null,
    val exams: List<StudyExam>? = null,
    val courseCount: Int? = null,
    val assignmentsUpdatedAt: Instant? = null,
    val assignmentError: String? = null,
    val examError: String? = null,
    val courseError: String? = null,
    // Part of equality even when two accounts have identical lists. Never persisted.
    internal val bindingRevision: Long = 0L,
) {
    fun pendingAssignments(now: Instant): List<StudyAssignment>? = assignments?.filter { it.isDue(now) }
}

class StudyViewModel : ViewModel() {
    private val modules = ServiceLocator.modules
    private val session = ServiceLocator.sessionStore
    private var revision = session.studyRevisions.value
    private val owner = session.loginName
    private val generation = session.generation
    private val access = StudyAccountAccess(session.accounts, modules, generation)
    private val browserToken = Any()
    private var browserAttached = false
    private val mutableState = MutableStateFlow(accountState())
    val state = mutableState.asStateFlow()
    internal val usesLegacyWebSession get() = session.studyLinked && session.importedStudy == null
    private var refreshJob: Job? = null
    private var refreshPermit: StudyReadPermit? = null
    private var accountJob: Job? = null
    private var passwordJob: Job? = null
    private var loaded = false
    internal val linkChanges = state.map { it.bindingRevision }.distinctUntilChanged()

    // A relink in another window invalidates the previous snapshot before this model
    // processes its next dispatch. Projections recheck the binding before each use.
    internal val bindingRevisions get() = session.studyRevisions
    internal fun ownsBinding(epoch: Long) = epoch == revision && isCurrentOwner()

    init {
        viewModelScope.launch {
            merge(session.studyRevisions, session.accounts.generations).collect {
                // A manual sign-in in this window advances revision synchronously. Dispatch
                // before processing changes from other windows or a backup restore.
                yield()
                val now = session.studyRevisions.value
                if (revision == now && isCampusOwner()) return@collect
                refreshJob?.cancel()
                refreshPermit = null
                accountJob?.cancel()
                if (!browserAttached) clearBrowser()
                revision = now
                loaded = false
                mutableState.value = accountState()
            }
        }
    }

    fun loadIfNeeded(allowed: (() -> Boolean)? = null) {
        if (mutableState.value.connected && !loaded) sync(allowRenewal = true, allowed)
    }

    private fun accountState(message: String? = null): StudyUiState {
        if (!isCampusOwner()) return StudyUiState(bindingRevision = revision)
        return StudyUiState(
            bindingRevision = revision,
            connected = session.studyLinked || session.canRenewStudy,
            savedPassword = session.hasStudyPassword,
            accountMessage = message ?: if (session.hasStudyPassword && !session.canRenewStudy) {
                "自动登录已暂停，请重新输入账号密码或使用网页登录"
            } else null,
        )
    }

    fun refresh() = sync(allowRenewal = true)

    internal fun refreshIf(allowed: () -> Boolean) = sync(allowRenewal = true, allowed)

    private fun sync(allowRenewal: Boolean, allowed: (() -> Boolean)? = null) {
        if (!modules.current.enabled(Builtin.Study) || !isCurrentOwner() ||
            !mutableState.value.connected || allowed?.invoke() == false) return
        if (refreshJob?.isActive == true) {
            refreshPermit?.join(allowed)
            return
        }
        if (mutableState.value.accountBusy) return
        val binding = ServiceLocator.study
        if (!binding.current() || !isCurrentOwner()) return
        val permit = StudyReadPermit(allowed)
        refreshPermit = permit
        mutableState.value = mutableState.value.copy(refreshing = true)
        refreshJob = viewModelScope.launchFor(modules, Builtin.Study) {
            try {
                val outcome = attempt {
                    withContext(permit) {
                        permit.check()
                        binding.read {
                            if (!binding.current() || !isCurrentOwner()) throw CancellationException()
                            permit.check()
                            refresh(
                                linked = session.studyLinked,
                                canRenew = allowRenewal && session.canRenewStudy,
                                renew = {
                                    permit.check()
                                    renew()
                                },
                            ) { progress ->
                                permit.check()
                                if (binding.current() && isCurrentOwner()) showProgress(progress)
                            }
                        }
                    }
                }
                if (permit.current() && isCurrentOwner() && binding.current()) finishSync(outcome)
            } finally {
                val last = mutableState.value
                // Drop short-lived callbacks, but never clear the next batch's authorization.
                if (refreshPermit === permit) {
                    refreshPermit = null
                    if (isCurrentOwner() && last.refreshing) {
                        mutableState.value = last.copy(
                            refreshing = false, accountBusy = false,
                            accountMessage = if (last.accountBusy) null else last.accountMessage,
                        )
                    }
                }
            }
        }
    }

    private fun finishSync(outcome: Result<StudyRefresh>) {
        val result = outcome.getOrNull()
        val batch = result?.batch
        val renewalMessage = when (result?.renewal) {
            StudyRenewal.RETRY_LATER -> "暂时无法登录学习通，请检查网络后刷新重试"
            StudyRenewal.VERIFICATION -> VERIFY_STUDY_LOGIN
            StudyRenewal.BROWSER_UNSUPPORTED -> studyBrowserHint()
            else -> null
        }
        if (batch == null || batch.bothListsExpired) {
            val pause = result?.pauseRenewal == true
            if (pause || result?.renewal == StudyRenewal.RETRY_LATER) {
                if (!access.commit { session.expireStudy(owner, generation, revision, pause) }) return
            }
            if (pause) {
                revision++
                loaded = false
                mutableState.value = accountState(renewalMessage ?: "学习通登录已过期，请在账号页重新登录")
                return
            }
            val message = renewalMessage ?: "暂时无法同步学习通，请刷新重试"
            mutableState.value = mutableState.value.copy(
                refreshing = false, accountBusy = false, accountMessage = message,
                assignmentError = message, examError = message,
            )
            return
        }
        loaded = true
        if (result.pauseRenewal && session.canRenewStudy) {
            if (!access.commit { session.pauseStudyRenewal(owner, generation, revision) }) return
            mutableState.value = mutableState.value.copy(
                accountMessage = renewalMessage ?: "部分学习通服务仍要求验证，自动登录已暂停",
            )
        } else if (renewalMessage != null) {
            mutableState.value = mutableState.value.copy(accountMessage = renewalMessage)
        }
        val previous = mutableState.value
        mutableState.value = previous.copy(
            refreshing = false,
            assignmentError = batch.homework.exceptionOrNull()?.userMessage("作业"),
            courseError = batch.courses.exceptionOrNull()?.userMessage("课程"),
            exams = batch.exams.getOrNull() ?: previous.exams,
            examError = batch.exams.exceptionOrNull()?.userMessage("考试"),
        )
    }

    private fun showProgress(progress: StudyProgress) {
        val previous = mutableState.value
        mutableState.value = previous.copy(
            assignments = progress.assignments(previous.assignments),
            exams = progress.exams ?: previous.exams,
            examError = if (progress.exams != null) null else previous.examError,
            courseCount = progress.courses?.size ?: previous.courseCount,
            assignmentsUpdatedAt = progress.fetchedAt ?: previous.assignmentsUpdatedAt,
            assignmentError = if (progress.homework != null) null else previous.assignmentError,
            courseError = if (progress.courses != null) null else previous.courseError,
        )
    }

    private suspend fun renew(): StudyRenewal {
        if (!isCurrentOwner()) throw CancellationException()
        if (!session.canRenewStudy) return StudyRenewal.VERIFICATION
        mutableState.value = mutableState.value.copy(accountBusy = true, accountMessage = "正在自动登录学习通…")
        val result = attempt {
            val credentials = withContext(Dispatchers.IO) {
                val blob = session.studyPassword(owner, generation, revision) ?: throw StudyInteractionRequired()
                try {
                    StudyCredentials.open(blob, owner)
                } catch (_: Exception) {
                    throw StudyInteractionRequired()
                }
            }
            login(credentials, renewing = true)
        }
        if (!isCurrentOwner()) throw CancellationException()
        mutableState.value = mutableState.value.copy(accountBusy = false, accountMessage = null)
        return when (result.exceptionOrNull()) {
            null -> StudyRenewal.SUCCESS
            is StudyBrowserUnsupported -> StudyRenewal.BROWSER_UNSUPPORTED
            is StudyInteractionRequired, is StudySignInRequired -> StudyRenewal.VERIFICATION
            else -> StudyRenewal.RETRY_LATER
        }
    }

    fun signIn(expected: Long, account: String, password: String) {
        if (!ownsBinding(expected) || mutableState.value.accountBusy || mutableState.value.signingIn) return
        val credentials = try {
            StudyCredentials(account.trim(), password)
        } catch (_: IllegalArgumentException) {
            mutableState.value = mutableState.value.copy(accountMessage = "请输入有效的手机号或超星号及密码")
            return
        }
        refreshJob?.cancel()
        mutableState.value = mutableState.value.copy(refreshing = false, accountBusy = true, accountMessage = "正在登录学习通…")
        accountJob = viewModelScope.launch {
            val result = attempt { login(credentials, renewing = false) }
            if (!isCurrentOwner()) return@launch
            val error = result.exceptionOrNull()
            if (error != null) {
                mutableState.value = mutableState.value.copy(accountBusy = false, accountMessage = error.loginMessage())
                return@launch
            }
            loaded = false
            mutableState.value = accountState()
            sync(allowRenewal = false)
        }
        passwordJob = accountJob
    }

    private suspend fun login(credentials: StudyCredentials, renewing: Boolean) {
        val permit = kotlin.coroutines.coroutineContext[StudyReadPermit]
        val cookies = ServiceLocator.studyLogin.signIn(credentials) { isCurrentOwner() && permit?.current() != false }
        permit?.check()
        if (!isCurrentOwner()) throw CancellationException()
        StudyWebClient(session, cookies, revision).courses()
        val (password, encrypted) = withContext(Dispatchers.IO) {
            credentials.seal(owner) to StudyWebClient.sealSession(cookies, owner)
        }
        val replaceWebLogin = session.studyLinked && !session.hasStudyPassword
        permit?.check()
        val saved = access.commit { session.saveStudyLogin(owner, generation, revision, password, encrypted, renewing) }
        if (!saved) {
            if (renewing && isCurrentOwner() && !session.canRenewStudy) throw StudyInteractionRequired()
            throw CancellationException()
        }
        if (!renewing) revision++
        if (replaceWebLogin && session.studyBrowser.acquire(browserToken)) clearBrowser()
    }

    private fun Throwable.loginMessage() = when (this) {
        is StudyBrowserUnsupported -> studyBrowserHint()
        is StudyInteractionRequired, is StudySignInRequired -> VERIFY_STUDY_LOGIN
        else -> "学习通登录未完成，请检查网络后重试，或使用网页登录"
    }

    fun startSignIn(expected: Long) = resetConnection(expected, openLogin = true)

    fun signOut(expected: Long) = resetConnection(expected, openLogin = false)

    internal fun browserOpened() {
        browserAttached = true
        val state = mutableState.value
        if (!state.signingIn || state.browserReady || state.accountBusy) return
        if (!isCurrentOwner() || !session.studyBrowser.owns(browserToken)) {
            finishBrowserSetup()
            return
        }
        prepareBrowser(openLogin = true)
    }

    internal fun browserClosed() {
        browserAttached = false
        if (!mutableState.value.signingIn) clearBrowser()
    }

    private fun clearBrowser() {
        // A cancelled request that never created a browser cannot invalidate a live legacy profile.
        if (usesLegacyWebSession) {
            session.studyBrowser.release(browserToken)
            return
        }
        session.studyBrowser.clear(browserToken) { done ->
            val manager = defaultCookiesOrNull()
            if (manager == null) done() else manager.removeAllCookies { done() }
        }
    }

    fun cancelSignIn() {
        // This model outlives the page. Cancel only a manual submission, never a refresh's renewal.
        val password = passwordJob
        if (password != null && password === accountJob && password.isActive) {
            password.cancel()
            passwordJob = null
            mutableState.value = mutableState.value.copy(accountBusy = false, accountMessage = null)
        }
        if (!session.studyBrowser.owns(browserToken)) return
        if (mutableState.value.signingIn || mutableState.value.accountBusy) {
            accountJob?.cancel()
            mutableState.value = accountState()
        }
        if (!browserAttached) clearBrowser()
    }

    override fun onCleared() {
        cancelSignIn()
    }

    fun verifySignIn(onConnected: () -> Unit) {
        if (!mutableState.value.browserReady || accountJob?.isActive == true ||
            !isCurrentOwner() || !session.studyBrowser.owns(browserToken)) return
        mutableState.value = mutableState.value.copy(accountBusy = true, accountMessage = null)
        accountJob = viewModelScope.launch {
            val result = attempt {
                val manager = defaultCookiesOrNull() ?: throw StudyBrowserUnsupported()
                val candidate = StudyWebClient.capture(manager)
                val count = StudyWebClient(session, candidate, revision).courses().size
                val sealed = withContext(Dispatchers.IO) { StudyWebClient.sealSession(candidate, owner) }
                // Never validate account A and then bind a different live WebView session.
                if (candidate != StudyWebClient.capture(manager)) throw StudySignInRequired()
                count to sealed
            }
            if (!isCurrentOwner() || !session.studyBrowser.owns(browserToken)) return@launch
            val verified = result.getOrNull()
            val accepted = verified != null && access.commit {
                session.replaceStudyWebSession(verified.second, owner, generation, revision)
            }
            if (accepted) {
                revision++
                // The outgoing WebView can still mutate the cookie jar during its transition.
                // Keep the exclusive lease through AndroidView.onRelease and asynchronous cleanup.
                loaded = false
                mutableState.value = StudyUiState(bindingRevision = revision, connected = true, courseCount = verified.first)
                if (!browserAttached) clearBrowser()
                refresh()
                onConnected()
            } else {
                val message = when (result.exceptionOrNull()) {
                    is StudySignInRequired -> "请先在网页完成登录，再验证连接"
                    is StudyBrowserUnsupported -> STUDY_WEBVIEW_UNAVAILABLE
                    else -> "暂时无法验证学习通账号，请检查网络后重试"
                }
                mutableState.value = mutableState.value.copy(accountBusy = false, accountMessage = message)
            }
        }
    }

    private fun resetConnection(expected: Long, openLogin: Boolean) {
        if (!ownsBinding(expected) || mutableState.value.accountBusy) return
        if (!session.studyBrowser.acquire(browserToken)) {
            mutableState.value = mutableState.value.copy(accountMessage = "请先在另一窗口结束学习通网页登录")
            return
        }
        if (openLogin && defaultCookiesOrNull() == null) {
            session.studyBrowser.release(browserToken)
            mutableState.value = mutableState.value.copy(accountMessage = STUDY_WEBVIEW_UNAVAILABLE)
            return
        }
        accountJob?.cancel()
        refreshJob?.cancel()
        loaded = false
        if (openLogin) {
            // Opening the page only reserves the profile. Wait for the actual WebView before
            // touching a live binding. The browser stays blank until the cookie purge finishes.
            mutableState.value = StudyUiState(bindingRevision = revision, signingIn = true)
        } else {
            prepareBrowser(openLogin = false)
        }
    }

    /** Leave the blank page even if setup lost its account. A mounted browser retains its
     * exclusive lease until onRelease, including while the outgoing screen is animating. */
    private fun finishBrowserSetup(message: String? = null) {
        mutableState.value = if (isCurrentOwner()) accountState(message) else StudyUiState(bindingRevision = revision)
        if (!browserAttached) session.studyBrowser.release(browserToken)
    }

    private fun prepareBrowser(openLogin: Boolean) {
        val manager = defaultCookiesOrNull()
        if (openLogin && manager == null) {
            finishBrowserSetup(STUDY_WEBVIEW_UNAVAILABLE)
            return
        }
        // Retain a sealed session on cancellation. Old builds kept the live jar as the only
        // session, which must be unlinked before the page is allowed to mutate that jar.
        if (!openLogin || usesLegacyWebSession) {
            if (!access.commit { session.replaceStudyWebSession(null, owner, generation, revision) }) {
                finishBrowserSetup()
                return
            }
            revision++
        }
        if (manager == null) {
            finishBrowserSetup("已退出学习通。系统 WebView 不可用，暂时无法清理网页数据")
            return
        }
        mutableState.value = StudyUiState(bindingRevision = revision, signingIn = openLogin, accountBusy = true)
        accountJob = viewModelScope.launch {
            val result = attempt {
                suspendCancellableCoroutine { continuation ->
                    manager.removeAllCookies {
                        if (continuation.isActive) continuation.resume(Unit)
                    }
                }
                manager.flush()
            }
            if (!session.studyBrowser.owns(browserToken)) return@launch
            if (openLogin && result.isSuccess && isCurrentOwner()) {
                mutableState.value = StudyUiState(bindingRevision = revision, signingIn = true, browserReady = true)
            } else {
                finishBrowserSetup(if (result.isFailure) "无法清理网页登录状态，请检查系统 WebView" else null)
            }
        }
    }

    private fun isCurrentOwner() = revision == session.studyRevisions.value && isCampusOwner()

    private fun isCampusOwner() = access.current() && owner.isNotBlank() && owner == session.loginName

    private suspend fun <T> attempt(block: suspend () -> T): Result<T> = try {
        Result.success(block())
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        Result.failure(error)
    }

    private fun Throwable.userMessage(section: String): String = when (this) {
        is StudyBrowserUnsupported -> STUDY_WEBVIEW_UNAVAILABLE
        is StudySignInRequired -> "学习通要求重新登录，暂时无法更新$section"
        is StudyPageChangedException -> "无法识别学习通的${section}页面，请刷新重试"
        else -> "暂时无法更新$section，请检查网络后重试"
    }
}
