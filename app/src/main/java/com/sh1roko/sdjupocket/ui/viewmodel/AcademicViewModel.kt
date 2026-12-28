package com.sh1roko.sdjupocket.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sh1roko.sdjupocket.contracts.academic.ExamGroup
import com.sh1roko.sdjupocket.contracts.academic.GradeTerm
import com.sh1roko.sdjupocket.contracts.academic.TrainingPlan
import com.sh1roko.sdjupocket.contracts.academic.AcademicOrigin
import com.sh1roko.sdjupocket.contracts.academic.AcademicReader
import com.sh1roko.sdjupocket.contracts.academic.AcademicService
import com.sh1roko.sdjupocket.data.model.CasException
import com.sh1roko.sdjupocket.data.remote.jwgl.AcademicError
import com.sh1roko.sdjupocket.data.remote.jwgl.WebExpired
import com.sh1roko.sdjupocket.data.session.launchFor
import com.sh1roko.sdjupocket.di.ServiceLocator
import com.sh1roko.sdjupocket.modules.Builtin
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal class AcademicState<T>(
    val data: T? = null,
    val loading: Boolean = false,
    val updated: String? = null,
    val error: String? = null,
    val fetchedAt: Long = 0,
) {
    fun needsRefresh(): Boolean = !loading &&
        (data == null || error != null || System.currentTimeMillis() - fetchedAt !in 0L..60_000L)
}

internal class AcademicViewModel : ViewModel() {
    private val modules = ServiceLocator.modules
    private val service = ServiceLocator.academic
    private val examState = MutableStateFlow(AcademicState<List<ExamGroup>>())
    private val gradeState = MutableStateFlow(AcademicState<List<GradeTerm>>())
    private val planState = MutableStateFlow(AcademicState<TrainingPlan>())
    val exams = examState.asStateFlow()
    val grades = gradeState.asStateFlow()
    val plan = planState.asStateFlow()

    fun loadExams() = load(examState) { exams }
    fun loadGrades() = load(gradeState) { grades }
    fun loadPlan() = load(planState) { plan }

    private val format = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
    private fun updated(time: Long) = format.format(Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()))

    private fun <T : Any> load(
        state: MutableStateFlow<AcademicState<T>>,
        section: AcademicService.() -> AcademicReader<T>,
    ) {
        val old = state.value
        if (old.loading || !service.current()) return
        state.value = AcademicState(old.data, loading = true, updated = old.updated, fetchedAt = old.fetchedAt)
        viewModelScope.launchFor(modules, Builtin.Academic) {
            try {
                service.read {
                    val reader = section()
                    // Another window can restore a backup while this page still has a result.
                    reader.cached()?.let {
                        if (!service.current()) return@read
                        if (it.data !== old.data || it.fetchedAt != old.fetchedAt) {
                            state.value = AcademicState(it.data, true, updated(it.fetchedAt), fetchedAt = it.fetchedAt)
                        }
                    }
                    if (!service.current()) return@read
                    val snapshot = reader.refresh() ?: throw AcademicError("暂无本地记录")
                    if (!service.current()) return@read
                    val warning = if (snapshot.origin == AcademicOrigin.UNSAVED) {
                        "已更新，但未能保存到本机，请检查存储空间"
                    } else null
                    state.value = AcademicState(
                        snapshot.data, updated = updated(snapshot.fetchedAt), error = warning, fetchedAt = snapshot.fetchedAt,
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (!service.current()) return@launchFor
                val notice = when (failure) {
                    is AcademicError -> failure.notice
                    is CasException -> "统一认证未通过，请检查校园账号登录状态"
                    is WebExpired -> "教务登录已过期，请刷新或重新登录校园账号"
                    is IOException -> "无法连接教务系统，请检查网络后重试"
                    else -> "教务数据格式异常，暂时无法显示"
                }
                val last = state.value
                state.value = AcademicState(last.data, updated = last.updated, error = notice, fetchedAt = last.fetchedAt)
            }
        }
    }
}
