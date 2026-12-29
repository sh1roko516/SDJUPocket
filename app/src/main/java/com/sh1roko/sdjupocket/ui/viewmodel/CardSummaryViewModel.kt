package com.sh1roko.sdjupocket.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sh1roko.sdjupocket.contracts.card.CardData
import com.sh1roko.sdjupocket.contracts.card.cardToday
import com.sh1roko.sdjupocket.data.repository.ErrorMessages
import com.sh1roko.sdjupocket.di.ServiceLocator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate

internal data class CardSummaryState(
    val loading: Boolean = false,
    val cardAvailable: Boolean = false,
    val cardBalance: Double? = null,
    val balanceDate: String = "",
    val weekSpend: Double = 0.0,
    val monthSpend: Double = 0.0,
    val todaySpend: Double = 0.0,
    val cardError: String? = null,
)

/** Summary queries use the bounded day/week/month aggregate, never the full transaction list. */
internal class CardSummaryViewModel : ViewModel() {
    private val binding = ServiceLocator.card
    private val state = MutableStateFlow(CardSummaryState())
    val uiState = state.asStateFlow()
    private var observer: Job? = null
    private var request: Job? = null
    private var appliedRevision = -1L
    private var appliedDay: LocalDate? = null

    fun show() {
        if (!binding.current()) return
        hide()
        if (request == null) load(false)
        observer = viewModelScope.launch {
            val updates = binding.read { historyUpdates }
            updates.collect { revision ->
                val running = request
                if (running?.isActive == true) {
                    running.join()
                    if (running !== request) return@collect
                }
                // Returning from details may cross midnight without a new ledger entry.
                if (revision <= appliedRevision && appliedDay == cardToday()) return@collect
                val data = cached()
                if (running === request && data?.available == true) publish(data)
            }
        }
    }

    fun hide() {
        observer?.cancel()
        observer = null
    }

    fun load(force: Boolean) {
        if (!binding.current() || request?.isActive == true) return
        request = viewModelScope.launch {
            state.update { it.copy(loading = true, cardError = null) }
            try {
                if (!state.value.cardAvailable) cached()?.takeIf { it.available }?.let { publish(it) }
                publish(binding.read { load(forceRefresh = force, overview = true) })
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                state.update { it.copy(cardError = ErrorMessages.friendly(failure) ?: "校园卡加载失败") }
            } finally {
                state.update { it.copy(loading = false) }
            }
        }
    }

    private suspend fun cached(): CardData? = try {
        binding.read { localData(overview = true) }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    private fun publish(data: CardData) {
        appliedRevision = data.revision
        appliedDay = data.asOf
        state.update {
            it.copy(
                cardAvailable = data.available,
                cardBalance = data.balance,
                todaySpend = data.todaySpend,
                weekSpend = data.weekSpend,
                monthSpend = data.monthSpend,
                balanceDate = data.updatedAt,
                cardError = data.message,
            )
        }
    }
}
