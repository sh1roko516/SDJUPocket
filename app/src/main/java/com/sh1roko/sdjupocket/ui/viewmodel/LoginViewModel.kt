package com.sh1roko.sdjupocket.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sh1roko.sdjupocket.di.ServiceLocator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class LoginUiState(
    val username: String = "",
    val password: String = "",
    val loading: Boolean = false,
    val error: String? = null,
    val completedGeneration: Long? = null,
)

internal fun LoginUiState.afterConsumption(consumed: Long?) =
    LoginUiState(loading = loading, completedGeneration = completedGeneration?.takeUnless { it == consumed })

/** 登录页 MVVM：所有网络调用都在这里发起，Composable 只管渲染。 */
class LoginViewModel : ViewModel() {

    private val authRepository get() = ServiceLocator.authRepository
    val generations = ServiceLocator.sessionStore.accounts.generations
    fun signedIn() = ServiceLocator.sessionStore.isLoggedIn
    private var inputGeneration = generations.value

    private val _uiState = MutableStateFlow(LoginUiState())
    val uiState: StateFlow<LoginUiState> = _uiState.asStateFlow()

    fun onUsernameChange(value: String) {
        _uiState.update { it.copy(username = value, error = null) }
    }

    fun onPasswordChange(value: String) {
        _uiState.update { it.copy(password = value, error = null) }
    }

    fun resetInputs(generation: Long, consumed: Long?) {
        inputGeneration = generation
        // The login result can arrive between composition and the effect that clears the fields.
        _uiState.update { it.afterConsumption(consumed) }
    }

    fun inputsChangedOwner(generation: Long) = inputGeneration != generation

    fun login(generation: Long, publish: (Long) -> Unit) {
        val state = _uiState.value
        if (state.loading || inputsChangedOwner(generation) || generation != generations.value) return
        val visit = ServiceLocator.schoolChanges.value
        if (!visit.current() || !ServiceLocator.modules.current.services.portal) {
            _uiState.update { it.copy(error = "当前学校暂不支持校园账号登录") }
            return
        }
        if (state.username.isBlank() || state.password.isBlank()) {
            _uiState.update { it.copy(error = "请输入学号和密码") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(loading = true, error = null) }
            runCatching { authRepository.login(state.username.trim(), state.password, generation, visit) }
                .onSuccess { completed ->
                    // Publish the destination before a recreated window can admit this identity.
                    publish(completed)
                    _uiState.value = LoginUiState(completedGeneration = completed)
                }
                .onFailure { e ->
                    if (!visit.current() || generations.value != generation || e is CancellationException) {
                        _uiState.value = LoginUiState()
                        return@onFailure
                    }
                    _uiState.update {
                        it.copy(
                            loading = false,
                            error = com.sh1roko.sdjupocket.data.repository.ErrorMessages.friendly(e)
                                ?: "登录失败，请检查网络后重试",
                        )
                    }
                }
        }
    }
}
