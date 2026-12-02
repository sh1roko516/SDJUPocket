package com.sh1roko.sdjupocket.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sh1roko.sdjupocket.di.ServiceLocator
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
    val success: Boolean = false,
)

/** 登录页 MVVM：所有网络调用都在这里发起，Composable 只管渲染。 */
class LoginViewModel : ViewModel() {

    private val authRepository = ServiceLocator.authRepository

    private val _uiState = MutableStateFlow(LoginUiState())
    val uiState: StateFlow<LoginUiState> = _uiState.asStateFlow()

    fun onUsernameChange(value: String) {
        _uiState.update { it.copy(username = value, error = null) }
    }

    fun onPasswordChange(value: String) {
        _uiState.update { it.copy(password = value, error = null) }
    }

    fun consumeSuccess() {
        _uiState.update { it.copy(success = false, password = "") }
    }

    fun login() {
        val state = _uiState.value
        if (state.loading) return
        if (state.username.isBlank() || state.password.isBlank()) {
            _uiState.update { it.copy(error = "请输入学号和密码") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(loading = true, error = null) }
            runCatching { authRepository.login(state.username.trim(), state.password) }
                .onSuccess {
                    _uiState.update { it.copy(loading = false, success = true) }
                }
                .onFailure { e ->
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
