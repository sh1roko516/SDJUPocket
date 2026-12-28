package com.sh1roko.sdjupocket.ui.viewmodel

import android.webkit.CookieManager
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sh1roko.sdjupocket.contracts.study.StudyProgress
import com.sh1roko.sdjupocket.contracts.study.StudyAssignment
import com.sh1roko.sdjupocket.contracts.study.StudyExam
import com.sh1roko.sdjupocket.contracts.study.StudyPageChangedException
import com.sh1roko.sdjupocket.contracts.study.StudySignInRequired
import com.sh1roko.sdjupocket.data.local.StudyCredentials
import com.sh1roko.sdjupocket.data.remote.study.StudyBrowserUnsupported
import com.sh1roko.sdjupocket.data.remote.study.StudyInteractionRequired
import com.sh1roko.sdjupocket.data.remote.study.StudyWebClient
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield

data class StudyUiState(
    val connected: Boolean = false,
    val savedPassword: Boolean = false,
    val refreshing: Boolean = false,
    val signingIn: Boolean = false,
    val accountBusy: Boolean = false,
    val accountMessage: String? = null,
    val assignments: List<StudyAssignment>? = null,
    val exams: List<StudyExam>? = null,
    val courseCount: Int? = null,
    val assignmentsUpdatedAt: Instant? = null,
    val assignmentError: String? = null,
    val examError: String? = null,
    val courseError: String? = null,
) {
    fun pendingAssignments(now: Instant): List<StudyAssignment>? = assignments?.filter { it.isDue(now) }
}

class StudyViewModel : ViewModel() {
    private val modules = ServiceLocator.modules
    private val activation = modules.current.activation(Builtin.Study)
    private val session = ServiceLocator.sessionStore
    private var revision = session.studyRevisions.value
    private val owner = session.loginName
    private val generation = session.generation
    private val mutableState = MutableStateFlow(accountState())
    val state = mutableState.asStateFlow()
    private var refreshJob: Job? = null
    private var accountJob: Job? = null
    private var loaded = false
    private val link = MutableStateFlow(revision)
    internal val linkChanges = link.asStateFlow()

    init {
        viewModelScope.launch {
            session.studyRevisions.collect {
                // A manual sign-in in this window advances revision synchronously. Dispatch
                // before processing changes from other windows or a backup restore.
                yield()
                val now = session.studyRevisions.value
                if (revision == now || !isCampusOwner()) return@collect
                refreshJob?.cancel()
                accountJob?.cancel()
                revision = now
                loaded = false
                mutableState.value = accountState()
                link.value = now
            }
        }
    }

    fun loadIfNeeded() {
        if (mutableState.value.connected && !loaded) refresh()
    }

    private fun accountState(message: String? = null) = StudyUiState(
        connected = session.studyLinked || session.canRenewStudy,
        savedPassword = session.hasStudyPassword,
        accountMessage = message ?: if (session.hasStudyPassword && !session.canRenewStudy) {
            "自动登录已暂停，请重新输入账号密码或使用网页登录"
        } else null,
    )

    fun refresh() = sync(allowRenewal = true)

    private fun sync(allowRenewal: Boolean) {
        if (modules.current.activation(Builtin.Study) !== activation || !modules.current.enabled(Builtin.Study)) return
        if (!isCurrentOwner() || !mutableState.value.connected || mutableState.value.accountBusy ||
            refreshJob?.isActive == true) return
        val binding = ServiceLocator.study
        if (!binding.current() || !isCurrentOwner()) return
        mutableState.value = mutableState.value.copy(refreshing = true)
        refreshJob = viewModelScope.launchFor(modules, Builtin.Study) {
            val outcome = attempt {
                binding.read {
                    if (!binding.current() || !isCurrentOwner()) throw CancellationException()
                    refresh(
                        linked = session.studyLinked,
                        canRenew = allowRenewal && session.canRenewStudy,
                        renew = ::renew,
                    ) { progress ->
                        if (binding.current() && isCurrentOwner()) showProgress(progress)
                    }
                }
            }
            if (!isCurrentOwner() || !binding.current()) return@launchFor
            val batch = outcome.getOrNull()
            if (batch == null) {
                val previous = mutableState.value
                val error = outcome.exceptionOrNull()
                mutableState.value = previous.copy(
                    refreshing = false,
                    accountBusy = false,
                    assignmentError = error?.userMessage("作业") ?: previous.assignmentError,
                    examError = error?.userMessage("考试") ?: previous.examError,
                )
                return@launchFor
            }
            loaded = true
            if (batch.bothListsExpired) {
                if (!session.expireStudy(owner, generation, revision, pause = true)) return@launchFor
                revision++
                mutableState.value = accountState("学习通登录已过期，请在账号页重新登录")
                return@launchFor
            }
            // A single unavailable service must not hide the other list or trigger repeated logins.
            if (batch.expired && session.canRenewStudy) {
                session.pauseStudyRenewal(owner, generation, revision)
                mutableState.value = mutableState.value.copy(accountMessage = "部分学习通服务仍要求验证，自动登录已暂停")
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
    }

    private fun showProgress(progress: StudyProgress) {
        val previous = mutableState.value
        mutableState.value = previous.copy(
            assignments = progress.assignments(previous.assignments),
            courseCount = progress.courses?.size ?: previous.courseCount,
            assignmentsUpdatedAt = progress.fetchedAt ?: previous.assignmentsUpdatedAt,
            assignmentError = if (progress.homework != null) null else previous.assignmentError,
            courseError = if (progress.courses != null) null else previous.courseError,
        )
    }

    private suspend fun renew(partial: Boolean): Boolean {
        if (modules.current.activation(Builtin.Study) !== activation || !isCurrentOwner() || !session.canRenewStudy) return false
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
        if (!isCurrentOwner() || modules.current.activation(Builtin.Study) !== activation) return false
        val error = result.exceptionOrNull()
        if (error == null) {
            mutableState.value = mutableState.value.copy(accountBusy = false, accountMessage = null)
            return true
        }
        val pause = error is StudyInteractionRequired || error is StudySignInRequired || error is StudyBrowserUnsupported
        if (partial) {
            if (pause) session.pauseStudyRenewal(owner, generation, revision)
            mutableState.value = mutableState.value.copy(accountBusy = false, accountMessage = error.loginMessage())
            return false
        }
        if (!session.expireStudy(owner, generation, revision, pause)) return false
        if (pause) revision++
        val message = error.loginMessage()
        mutableState.value = if (pause) accountState(message) else mutableState.value.copy(
            refreshing = false, accountBusy = false, accountMessage = message, assignmentError = message, examError = message,
        )
        return false
    }

    fun signIn(account: String, password: String) {
        if (!isCurrentOwner() || mutableState.value.accountBusy || mutableState.value.signingIn) return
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
    }

    private suspend fun login(credentials: StudyCredentials, renewing: Boolean) {
        val cookies = ServiceLocator.studyLogin.signIn(credentials, ::isCurrentOwner)
        if (!isCurrentOwner()) throw CancellationException()
        StudyWebClient(session, cookies, revision).courses()
        val (password, encrypted) = withContext(Dispatchers.IO) {
            credentials.seal(owner) to StudyWebClient.sealSession(cookies, owner)
        }
        val replaceWebLogin = session.studyLinked && session.importedStudy == null
        if (!session.saveStudyLogin(owner, generation, revision, password, encrypted, renewing)) {
            throw CancellationException()
        }
        if (!renewing) revision++
        if (replaceWebLogin) CookieManager.getInstance().removeAllCookies(null)
    }

    private fun Throwable.loginMessage() = when (this) {
        is StudyBrowserUnsupported -> "请更新系统 WebView，或使用网页登录"
        is StudyInteractionRequired, is StudySignInRequired -> "请核对账号和密码。如需验证码或二次验证，请使用网页登录"
        else -> "学习通登录未完成，请检查网络后重试，或使用网页登录"
    }

    fun startSignIn() = resetConnection(openLogin = true)

    fun signOut() = resetConnection(openLogin = false)

    fun cancelSignIn() {
        accountJob?.cancel()
        if (mutableState.value.signingIn) mutableState.value = accountState()
    }

    fun verifySignIn(onConnected: () -> Unit) {
        if (!mutableState.value.signingIn || accountJob?.isActive == true) return
        mutableState.value = mutableState.value.copy(accountBusy = true, accountMessage = null)
        accountJob = viewModelScope.launch {
            val result = attempt { StudyWebClient(session, StudyWebClient.capture(CookieManager.getInstance()), revision).courses() }
            if (!isCurrentOwner()) return@launch
            if (result.isSuccess && session.setStudyLinked(true, owner, generation, revision)) {
                revision++
                CookieManager.getInstance().flush()
                mutableState.value = StudyUiState(connected = true, courseCount = result.getOrThrow().size)
                refresh()
                onConnected()
            } else {
                val message = if (result.exceptionOrNull() is StudySignInRequired) "请先在网页完成登录，再验证连接"
                else "暂时无法验证学习通账号，请检查网络后重试"
                mutableState.value = mutableState.value.copy(accountBusy = false, accountMessage = message)
            }
        }
    }

    private fun resetConnection(openLogin: Boolean) {
        if (!isCurrentOwner()) return
        accountJob?.cancel()
        refreshJob?.cancel()
        loaded = false
        if (!openLogin || !session.hasStudyPassword) {
            if (!session.setStudyLinked(false, owner, generation, revision)) return
            revision++
        }
        mutableState.value = StudyUiState(accountBusy = true)
        accountJob = viewModelScope.launch {
            // Only manual learning sign-in uses the default WebView profile.
            suspendCancellableCoroutine { continuation ->
                CookieManager.getInstance().removeAllCookies {
                    if (continuation.isActive) continuation.resume(Unit)
                }
            }
            CookieManager.getInstance().flush()
            if (isCurrentOwner()) mutableState.value = StudyUiState(signingIn = openLogin)
        }
    }

    private fun isCurrentOwner() = revision == session.studyRevisions.value && isCampusOwner()

    private fun isCampusOwner() = generation == session.generation && owner.isNotBlank() && owner == session.loginName

    private suspend fun <T> attempt(block: suspend () -> T): Result<T> = try {
        Result.success(block())
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        Result.failure(error)
    }

    private fun Throwable.userMessage(section: String): String = when (this) {
        is StudySignInRequired -> "学习通要求重新登录，暂时无法更新$section"
        is StudyPageChangedException -> "无法识别学习通的${section}页面，请刷新重试"
        else -> "暂时无法更新$section，请检查网络后重试"
    }
}
