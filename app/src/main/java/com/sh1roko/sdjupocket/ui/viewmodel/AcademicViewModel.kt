package com.sh1roko.sdjupocket.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sh1roko.sdjupocket.data.model.CasException
import com.sh1roko.sdjupocket.data.remote.jwgl.AcademicError
import com.sh1roko.sdjupocket.data.remote.jwgl.ExamGroup
import com.sh1roko.sdjupocket.data.remote.jwgl.GradeTerm
import com.sh1roko.sdjupocket.data.remote.jwgl.TrainingPlan
import com.sh1roko.sdjupocket.data.remote.jwgl.WebExpired
import com.sh1roko.sdjupocket.di.ServiceLocator
import java.io.IOException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal class AcademicState<T>(
    val data: T? = null,
    val loading: Boolean = false,
    val updated: String? = null,
    val error: String? = null,
)

internal class AcademicViewModel : ViewModel() {
    private val repository = ServiceLocator.academicRepository()
    private val examState = MutableStateFlow(AcademicState<List<ExamGroup>>())
    private val gradeState = MutableStateFlow(AcademicState<List<GradeTerm>>())
    private val planState = MutableStateFlow(AcademicState<TrainingPlan>())
    val exams = examState.asStateFlow()
    val grades = gradeState.asStateFlow()
    val plan = planState.asStateFlow()

    fun loadExams() = load(examState, repository::exams)
    fun loadGrades() = load(gradeState) {
        val previous = gradeState.value.data.orEmpty().associateBy { it.semester }
        repository.grades().map { it.keepingPrevious(previous[it.semester]) }
    }
    fun loadPlan() = load(planState, repository::plan)

    private fun <T> load(state: MutableStateFlow<AcademicState<T>>, request: suspend () -> T) {
        val old = state.value
        if (old.loading) return
        state.value = AcademicState(old.data, loading = true, updated = old.updated)
        viewModelScope.launch {
            try {
                val result = request()
                val now = LocalDateTime.now().format(DateTimeFormatter.ofPattern("MM-dd HH:mm"))
                state.value = AcademicState(result, updated = now)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                val notice = when (failure) {
                    is AcademicError -> failure.notice
                    is CasException -> "统一认证未通过，请检查校园账号登录状态"
                    is WebExpired -> "教务登录已过期，请刷新或重新登录校园账号"
                    is IOException -> "无法连接教务系统，请检查网络后重试"
                    else -> "教务数据格式异常，暂时无法显示"
                }
                state.value = AcademicState(old.data, updated = old.updated, error = notice)
            }
        }
    }
}
