package com.sh1roko.sdjupocket.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sh1roko.sdjupocket.data.local.CampusDataChanges
import com.sh1roko.sdjupocket.data.remote.elec.ElecCredentialBus
import com.sh1roko.sdjupocket.data.repository.ElectricityRepository
import com.sh1roko.sdjupocket.data.repository.ErrorMessages
import com.sh1roko.sdjupocket.di.ServiceLocator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.sh1roko.sdjupocket.data.model.ElectricityHistory
import java.time.LocalDate

internal data class ElectricitySummaryState(
    val loading: Boolean = false,
    val roomNo: String = "",
    val electricityAvailable: Boolean = false,
    val remainingKwh: Double = 0.0,
    val yesterdayUsage: Double? = null,
    val powerDate: String = "",
    val estimatedDays: Double? = null,
    val electricityError: String? = null,
)

/** One per window and activation, regardless of the number of cards in its workspace. */
internal class ElectricitySummaryViewModel : ViewModel() {
    private val binding = ServiceLocator.electricity
    private val state = MutableStateFlow(ElectricitySummaryState(roomNo = ServiceLocator.electricityRoom))
    val uiState = state.asStateFlow()

    private var request: Job? = null
    private var observer: Job? = null
    private var loaded = false
    private var credentials = ElecCredentialBus.revision.value
    private var history = 0L
    private var appliedDay: LocalDate? = null

    private fun upToDate(revision: Long) =
        revision <= history && (appliedDay == null || appliedDay == ElectricityHistory.today())

    fun show() {
        if (!binding.current()) return
        hide()
        reconcile()
        observer = viewModelScope.launch {
            launch { ElecCredentialBus.revision.collect { reconcile() } }
            launch { CampusDataChanges.events.collect { reconcile() } }
            val source = withContext(Dispatchers.IO) { ServiceLocator.electricityRepository }
            source.historyUpdates.collect { revision ->
                if (upToDate(revision)) return@collect
                val running = request
                running?.join()
                if (request !== running || !binding.current() || upToDate(revision)) return@collect
                val data = try {
                    source.load(localOnly = true)
                } catch (_: CancellationException) {
                    // Changing rooms can retire an individual read. Retain the room observer.
                    currentCoroutineContext().ensureActive()
                    return@collect
                } catch (_: Exception) {
                    return@collect
                }
                if (request !== running || !binding.current() || !data.available ||
                    data.roomId != ServiceLocator.electricityRoom || data.roomId != state.value.roomNo) return@collect
                publish(data)
            }
        }
    }

    fun hide() {
        observer?.cancel()
        observer = null
    }

    private fun reconcile() {
        if (!loaded || state.value.roomNo != ServiceLocator.electricityRoom ||
            credentials != ElecCredentialBus.revision.value) load(false)
    }

    fun load(force: Boolean) {
        if (!binding.current()) return
        loaded = true
        credentials = ElecCredentialBus.revision.value
        request?.cancel()
        val room = ServiceLocator.electricityRoom
        if (room != state.value.roomNo) state.value = ElectricitySummaryState(roomNo = room)
        request = viewModelScope.launch {
            val mine = coroutineContext.job
            fun current() = mine.isActive && binding.current() && room == ServiceLocator.electricityRoom
            state.update { it.copy(loading = true, electricityError = null) }
            try {
                val source = withContext(Dispatchers.IO) {
                    ServiceLocator.electricityRepository.also { it.readRoomNo() }
                }
                if (!current()) {
                    if (mine.isActive && binding.current()) reconcile()
                    return@launch
                }
                if (room.isBlank()) return@launch
                if (!state.value.electricityAvailable) {
                    val cached = try {
                        source.load(localOnly = true)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        null
                    }
                    if (!current()) return@launch
                    if (cached?.available == true && cached.roomId == room) publish(cached)
                }
                val data = source.load(force)
                if (current() && (!data.available || data.roomId == room)) publish(data)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (current()) state.update {
                    it.copy(electricityError = ErrorMessages.friendly(failure) ?: "用电数据加载失败")
                }
            } finally {
                if (current()) state.update { it.copy(loading = false) }
            }
        }
    }

    private fun publish(data: ElectricityRepository.ElectricityData) {
        history = data.revision
        appliedDay = data.asOf
        state.update {
            it.copy(
                electricityAvailable = data.available,
                remainingKwh = data.remainingKwh,
                yesterdayUsage = data.yesterdayUsage,
                powerDate = data.updatedAt,
                estimatedDays = data.estimatedDays,
                electricityError = data.message,
            )
        }
    }
}
