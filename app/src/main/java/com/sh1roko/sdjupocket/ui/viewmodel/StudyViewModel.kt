package com.sh1roko.sdjupocket.ui.viewmodel

import android.webkit.CookieManager
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sh1roko.sdjupocket.data.remote.study.StudyAssignment
import com.sh1roko.sdjupocket.data.remote.study.StudyExam
import com.sh1roko.sdjupocket.data.remote.study.StudyPageChangedException
import com.sh1roko.sdjupocket.data.remote.study.StudySignInRequired
import com.sh1roko.sdjupocket.data.remote.study.StudyWebClient
import com.sh1roko.sdjupocket.di.ServiceLocator
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

data class StudyUiState(
    val connected: Boolean = false,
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
    private val session = ServiceLocator.sessionStore
    private val client = StudyWebClient(session)
    private val owner = session.loginName
    private val generation = session.generation
    private val mutableState = MutableStateFlow(StudyUiState(connected = session.studyLinked))
    val state = mutableState.asStateFlow()
    private var refreshJob: Job? = null
    private var accountJob: Job? = null
    private var loaded = false

    fun loadIfNeeded() {
        if (mutableState.value.connected && !loaded) refresh()
    }

    fun refresh() {
        if (!mutableState.value.connected || refreshJob?.isActive == true) return
        mutableState.value = mutableState.value.copy(refreshing = true)
        refreshJob = viewModelScope.launch {
            coroutineScope {
                val homeworkRequest = async { attempt { client.assignments() } }
                val courseRequest = async { attempt { client.courses() } }
                val courseResult = courseRequest.await()
                val courses = courseResult.getOrDefault(emptyMap())
                val examRequest = async { attempt { client.exams(courses) } }
                val homework = homeworkRequest.await()
                if (!isCurrentOwner()) return@coroutineScope
                val previous = mutableState.value
                val assignments = (homework.getOrNull() ?: previous.assignments)?.map { assignment ->
                    courses[assignment.courseId]?.let { assignment.copy(course = it) } ?: assignment
                }
                mutableState.value = previous.copy(
                    assignments = assignments,
                    courseCount = courseResult.getOrNull()?.size ?: previous.courseCount,
                    assignmentsUpdatedAt = if (homework.isSuccess) Instant.now() else previous.assignmentsUpdatedAt,
                    assignmentError = homework.exceptionOrNull()?.userMessage("作业"),
                    courseError = courseResult.exceptionOrNull()?.userMessage("课程"),
                )
                val exams = examRequest.await()
                if (!isCurrentOwner()) return@coroutineScope
                loaded = true
                if (homework.exceptionOrNull() is StudySignInRequired &&
                    exams.exceptionOrNull() is StudySignInRequired) {
                    session.setStudyLinked(false, owner, generation)
                    mutableState.value = StudyUiState(accountMessage = "学习通登录已过期，请重新登录")
                    return@coroutineScope
                }
                mutableState.value = mutableState.value.copy(
                    refreshing = false,
                    exams = exams.getOrNull() ?: previous.exams,
                    examError = exams.exceptionOrNull()?.userMessage("考试"),
                )
            }
        }
    }

    fun startSignIn() = resetConnection(openLogin = true)

    fun signOut() = resetConnection(openLogin = false)

    fun cancelSignIn() {
        accountJob?.cancel()
        if (mutableState.value.signingIn) mutableState.value = StudyUiState()
    }

    fun verifySignIn(onConnected: () -> Unit) {
        if (!mutableState.value.signingIn || accountJob?.isActive == true) return
        mutableState.value = mutableState.value.copy(accountBusy = true, accountMessage = null)
        accountJob = viewModelScope.launch {
            val result = attempt { client.courses() }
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
        if (accountJob?.isActive == true || !isCurrentOwner()) return
        refreshJob?.cancel()
        loaded = false
        session.setStudyLinked(false, owner, generation)
        mutableState.value = StudyUiState(accountBusy = true)
        accountJob = viewModelScope.launch {
            // The learning login is the only in-app WebView session.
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
