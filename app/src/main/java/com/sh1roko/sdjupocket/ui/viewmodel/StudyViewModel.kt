package com.sh1roko.sdjupocket.ui.viewmodel

import android.webkit.CookieManager
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sh1roko.sdjupocket.automation.encodeStudyReminders
import com.sh1roko.sdjupocket.data.local.StudyCredentials
import com.sh1roko.sdjupocket.data.remote.study.StudyAssignment
import com.sh1roko.sdjupocket.data.remote.study.StudyBrowserUnsupported
import com.sh1roko.sdjupocket.data.remote.study.StudyExam
import com.sh1roko.sdjupocket.data.remote.study.StudyInteractionRequired
import com.sh1roko.sdjupocket.data.remote.study.StudyPageChangedException
import com.sh1roko.sdjupocket.data.remote.study.StudySignInRequired
import com.sh1roko.sdjupocket.data.remote.study.StudyWebClient
import com.sh1roko.sdjupocket.data.session.AccountOperation
import com.sh1roko.sdjupocket.data.session.launchFor
import com.sh1roko.sdjupocket.di.ServiceLocator
import com.sh1roko.sdjupocket.modules.Builtin
import java.time.Instant
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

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
    private val client by lazy { StudyWebClient(session) }
    private val owner = session.loginName
    private val generation = session.generation
    private val mutableState = MutableStateFlow(accountState())
    val state = mutableState.asStateFlow()
    private var refreshJob: Job? = null
    private var accountJob: Job? = null
    private var loaded = false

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
        mutableState.value = mutableState.value.copy(refreshing = true)
        refreshJob = viewModelScope.launchFor(modules, Builtin.Study) {
            val batch = loadStudyBatch(
                linked = session.studyLinked,
                canRenew = allowRenewal && session.canRenewStudy,
                fetch = ::fetch,
                renew = ::renew,
            ) ?: return@launchFor
            if (!isCurrentOwner() || modules.current.activation(Builtin.Study) !== activation) return@launchFor
            loaded = true
            if (batch.bothListsExpired) {
                session.expireStudy(owner, generation, pause = true)
                mutableState.value = accountState("学习通登录已过期，请在账号页重新登录")
                return@launchFor
            }
            // A single unavailable service must not hide the other list or trigger repeated logins.
            if (batch.expired && session.canRenewStudy) {
                session.pauseStudyRenewal(owner, generation)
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

    private suspend fun fetch(): StudyBatch = coroutineScope {
        val operation = AccountOperation(session.accounts, modules, Builtin.Study)
        if (!isCurrentOwner() || modules.current.activation(Builtin.Study) !== activation) throw CancellationException()
        val ticket = session.beginStudyRefresh(owner, generation)
        val homeworkRequest = async(Dispatchers.IO) {
            val result = attempt { client.assignments() }
            // Publish independently of courses and exams. Failed requests invalidate the old
            // reminder snapshot even if the foreground page keeps displaying its last list.
            if (ticket != null) {
                val snapshot = result.getOrNull()?.let { encodeStudyReminders(owner, it, System.currentTimeMillis()) }
                operation.commit(coroutineContext) {
                    session.saveStudyReminders(owner, generation, ticket, snapshot)
                }
            }
            result
        }
        val courseResult = attempt { client.courses() }
        val courses = courseResult.getOrDefault(emptyMap())
        val examRequest = async { attempt { client.exams(courses) } }
        val homework = homeworkRequest.await()
        // Overview should not wait for the exam endpoint or its mobile fallback.
        if (isCurrentOwner() && modules.current.activation(Builtin.Study) === activation) {
            val previous = mutableState.value
            mutableState.value = previous.copy(
                assignments = (homework.getOrNull() ?: previous.assignments)?.map { assignment ->
                    courses[assignment.courseId]?.let { assignment.copy(course = it) } ?: assignment
                },
                courseCount = courseResult.getOrNull()?.size ?: previous.courseCount,
                assignmentsUpdatedAt = if (homework.isSuccess) Instant.now() else previous.assignmentsUpdatedAt,
                assignmentError = if (homework.isSuccess) null else previous.assignmentError,
                courseError = if (courseResult.isSuccess) null else previous.courseError,
            )
        }
        StudyBatch(homework, courseResult, examRequest.await())
    }

    private suspend fun renew(): Boolean {
        if (modules.current.activation(Builtin.Study) !== activation || !isCurrentOwner() || !session.canRenewStudy) return false
        mutableState.value = mutableState.value.copy(accountBusy = true, accountMessage = "正在自动登录学习通…")
        val result = attempt {
            val credentials = withContext(Dispatchers.IO) {
                val blob = session.studyPassword(owner, generation) ?: throw StudyInteractionRequired()
                try {
                    StudyCredentials.open(blob, owner)
                } catch (_: Exception) {
                    throw StudyInteractionRequired()
                }
            }
            login(credentials)
        }
        if (!isCurrentOwner() || modules.current.activation(Builtin.Study) !== activation) return false
        val error = result.exceptionOrNull()
        if (error == null) {
            mutableState.value = mutableState.value.copy(accountBusy = false, accountMessage = null)
            return true
        }
        val pause = error is StudyInteractionRequired || error is StudySignInRequired || error is StudyBrowserUnsupported
        session.expireStudy(owner, generation, pause)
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
            val result = attempt { login(credentials) }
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

    private suspend fun login(credentials: StudyCredentials) {
        val cookies = ServiceLocator.studyLogin.signIn(credentials, ::isCurrentOwner)
        if (!isCurrentOwner()) throw CancellationException()
        StudyWebClient(session, cookies).courses()
        val (password, encrypted) = withContext(Dispatchers.IO) {
            credentials.seal(owner) to StudyWebClient.sealSession(cookies, owner)
        }
        val replaceWebLogin = session.studyLinked && session.importedStudy == null
        check(session.saveStudyLogin(owner, generation, password, encrypted))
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
            val result = attempt { StudyWebClient(session, StudyWebClient.capture(CookieManager.getInstance())).courses() }
            if (!isCurrentOwner()) return@launch
            if (result.isSuccess && session.setStudyLinked(true, owner, generation)) {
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
        if (!openLogin || !session.hasStudyPassword) session.setStudyLinked(false, owner, generation)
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

    private fun isCurrentOwner() = generation == session.generation && owner.isNotBlank() && owner == session.loginName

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
