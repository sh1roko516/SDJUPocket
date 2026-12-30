package com.sh1roko.sdjupocket.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sh1roko.sdjupocket.data.repository.ErrorMessages
import com.sh1roko.sdjupocket.di.ServiceLocator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class OverviewUiState(
    val userName: String = "",
    val loginName: String = "",
    val loading: Boolean = false,
    val error: String? = null,
)

/** The host owns just the greeting. Registered cards refresh under their respective module owners. */
class OverviewViewModel : ViewModel() {
    private val session = ServiceLocator.sessionStore
    private val generation = session.generation
    private val state = MutableStateFlow(OverviewUiState(session.userName, session.loginName))
    val uiState = state.asStateFlow()

    // This host view model outlives a school switch, unlike a feature's own page model.
    private val schools = ServiceLocator.schoolChanges
    private var activeVisit = schools.value

    init {
        viewModelScope.launch {
            schools.collect { visit ->
                if (visit !== activeVisit && visit.current() && session.generation == generation) {
                    activeVisit = visit
                    state.value = OverviewUiState(session.userName, session.loginName)
                }
            }
        }
    }

    fun refresh() {
        if (session.generation != generation || state.value.loading) return
        val visit = activeVisit
        if (!visit.current() || !ServiceLocator.modules.current.services.portal) return
        viewModelScope.launch {
            state.update { it.copy(loading = true, error = null) }
            try {
                val user = withContext(Dispatchers.IO) {
                    session.accounts.check(generation)
                    visit.check()
                    ServiceLocator.authRepository.refreshUser(generation, visit)
                }
                session.accounts.check(generation)
                visit.check()
                state.value = OverviewUiState(user.userName, user.loginName)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (visit.current() && session.generation == generation) {
                    state.update { it.copy(error = ErrorMessages.friendly(failure) ?: "用户信息刷新失败") }
                }
            } finally {
                if (activeVisit === visit) state.update { it.copy(loading = false) }
            }
        }
    }
}
