package com.sh1roko.sdjupocket.ui.viewmodel

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Main-thread state machine. A verification belongs only to the visible security page. */
internal class PinFlow(
    private val state: MutableStateFlow<SecurityUiState>,
    private val scope: CoroutineScope,
    private val enabled: () -> Boolean,
    private val verify: suspend (String) -> Boolean,
    private val save: suspend (String) -> Unit,
    private val disable: suspend () -> Unit,
) {
    private var pending: CharArray? = null
    private var checking: Job? = null
    private var writing = false

    fun start(mode: PinMode) {
        if (state.value.busy || state.value.pinMode != null) return
        when (mode) {
            PinMode.Create -> if (enabled()) return
            PinMode.VerifyToChange, PinMode.VerifyToDisable -> if (!enabled()) return
            else -> return
        }
        state.update { it.copy(pinMode = mode, message = null) }
    }

    private fun forget() {
        pending?.fill('\u0000')
        pending = null
    }

    fun cancel() {
        checking?.cancel()
        checking = null
        forget()
        // A confirmed disk write runs to completion. Never overlap it with a new operation.
        state.update { it.copy(pinMode = null, message = null, busy = writing) }
    }

    fun submit(pin: String) {
        if (state.value.busy) return
        when (val mode = state.value.pinMode) {
            PinMode.Create -> {
                pending = pin.toCharArray()
                state.update { it.copy(pinMode = PinMode.ConfirmCreate, message = null) }
            }
            PinMode.ConfirmCreate -> {
                val matches = pending?.let { digits ->
                    digits.size == pin.length && digits.indices.all { digits[it] == pin[it] }
                } == true
                forget()
                if (matches) write(pin)
                else state.update { it.copy(pinMode = PinMode.Create, message = "两次输入不一致，请重新设置") }
            }
            PinMode.VerifyToChange, PinMode.VerifyToDisable -> {
                state.update { it.copy(busy = true, message = null) }
                checking = scope.launch {
                    val valid = try {
                        verify(pin)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        false
                    }
                    // Some synchronous verifiers finish after disposal even when cancelled.
                    ensureActive()
                    if (!valid) {
                        state.update { it.copy(busy = false, message = "PIN 不正确") }
                    } else if (mode == PinMode.VerifyToDisable) {
                        write(null)
                    } else {
                        state.update { it.copy(busy = false, pinMode = PinMode.Create, message = "请输入新的 PIN") }
                    }
                }
            }
            else -> Unit
        }
    }

    private fun write(pin: String?) {
        writing = true
        state.update { it.copy(busy = true, message = null) }
        scope.launch {
            val message = try {
                if (pin == null) {
                    disable()
                    "已关闭 PIN 与生物识别"
                } else {
                    save(pin)
                    "PIN 已设置"
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                "设置未完成，请重试"
            } finally {
                writing = false
            }
            val locked = enabled()
            state.update {
                it.copy(busy = false, pinEnabled = locked, biometricUnlock = locked && it.biometricUnlock,
                    pinMode = null, message = if (it.pinMode != null) message else null)
            }
        }
    }
}
