package com.sh1roko.sdjupocket.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sh1roko.sdjupocket.data.local.OverviewItem
import com.sh1roko.sdjupocket.data.model.ElectricityHistory
import com.sh1roko.sdjupocket.data.remote.elec.ElecCredentialBus
import com.sh1roko.sdjupocket.data.repository.ErrorMessages
import com.sh1roko.sdjupocket.data.repository.estimateElectricityDays
import com.sh1roko.sdjupocket.data.session.launchFor
import com.sh1roko.sdjupocket.di.ServiceLocator
import com.sh1roko.sdjupocket.modules.Builtin
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class OverviewUiState(
    val userName: String = "",
    val loginName: String = "",
    val loading: Boolean = false,
    val error: String? = null,
    // ---- 宿舍电量 ----
    val roomNo: String = "",
    val electricityAvailable: Boolean = false,
    val remainingKwh: Double = 0.0,
    val yesterdayUsage: Double? = null,
    val powerDate: String = "",
    val estimatedDays: Double? = null,
    val electricityError: String? = null,
    // ---- 校园卡 ----
    val cardAvailable: Boolean = false,
    val cardBalance: Double? = null,
    val balanceDate: String = "",
    val weekSpend: Double = 0.0,
    val monthSpend: Double = 0.0,
    val todaySpend: Double = 0.0,
    val cardError: String? = null,
)

/** Owns the profile and the two account-balance summaries. Other modules subscribe independently. */
class OverviewViewModel : ViewModel() {
    private val session = ServiceLocator.sessionStore
    private val accountGeneration = session.generation
    private val modules = ServiceLocator.modules
    private val snapshot = modules.current
    private fun current() = session.generation == accountGeneration && modules.current.let { next ->
        snapshot.activation(Builtin.Electricity) === next.activation(Builtin.Electricity) &&
            snapshot.activation(Builtin.Card) === next.activation(Builtin.Card)
    }

    private var electricityGeneration = 0L

    private val _uiState = MutableStateFlow(
        OverviewUiState(
            userName = session.userName,
            loginName = session.loginName,
        ),
    )
    val uiState: StateFlow<OverviewUiState> = _uiState.asStateFlow()

    // Resolve lazy repositories on IO too. A session switch while the work is queued must
    // never let an old overview start work in the new account.
    private suspend fun <R, T> readOnIo(repository: () -> R, block: suspend R.() -> T): T =
        withContext(Dispatchers.IO) {
            session.accounts.check(accountGeneration)
            val source = repository()
            session.accounts.check(accountGeneration)
            source.block().also { session.accounts.check(accountGeneration) }
        }

    private var electricityObserver: Job? = null
    private var credentialRevision = ElecCredentialBus.revision.value
    private var historyRevision = 0L

    private fun observeElectricity() =
        viewModelScope.launchFor(modules, Builtin.Electricity) {
            launch {
                ElecCredentialBus.revision.collect { version ->
                    if (version != credentialRevision) {
                        loadElectricity(force = false)
                        credentialRevision = version
                    }
                }
            }
            readOnIo(ServiceLocator::electricityRepository) { historyUpdates }.collect { version ->
                if (version == historyRevision) return@collect
                val generation = electricityGeneration
                val fresh = runCatching { readOnIo(ServiceLocator::electricityRepository) { load(localOnly = true) } }
                    .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
                    .getOrNull()
                if (fresh == null || !fresh.available || generation != electricityGeneration) return@collect
                historyRevision = version
                _uiState.update { state ->
                    if (!state.electricityAvailable || state.roomNo != fresh.roomId) return@update state
                    state.copy(
                        yesterdayUsage = fresh.yesterdayUsage,
                        estimatedDays = estimateElectricityDays(
                            state.remainingKwh,
                            fresh.usageByDate,
                            ElectricityHistory.today(),
                        ),
                    )
                }
            }
        }

    private var visible = emptyList<OverviewItem>()
    private var batches = 0

    /** Load newly visible cards and reconcile room changes made on the detail screen. */
    fun onScreenShown(items: List<OverviewItem>) {
        if (!current()) return
        val previous = visible
        visible = items.filter(modules.current::allows)
        val added = visible - previous.toSet()
        if (OverviewItem.Electricity in visible) {
            // Admission has already migrated and warmed this preference on IO.
            val room = ServiceLocator.electricityRoom
            val changed = room != _uiState.value.roomNo
            if (changed || OverviewItem.Electricity in added) credentialRevision = ElecCredentialBus.revision.value
            electricityObserver = observeElectricity()
            if (changed) {
                electricityGeneration++
                clearPreviousRoom(room)
                if (OverviewItem.Electricity !in added) {
                    viewModelScope.launchFor(modules, Builtin.Electricity) { loadElectricity(force = false) }
                }
            }
        }
        if (OverviewItem.Electricity in added || OverviewItem.Card in added) loadAll(added, force = false)
    }

    // Keep the loaded set across tab switches. StateFlow replays just the latest revision
    // on resume, so background updates do not force a full network refresh on each visit.
    fun onScreenHidden() {
        electricityObserver?.cancel()
        electricityObserver = null
    }

    /** 刷新用户信息以及已启用的电费和校园卡。 */
    fun refresh(items: List<OverviewItem>) {
        if (current()) loadAll(items.filter(modules.current::allows), force = true, refreshUser = true)
    }

    private fun loadAll(items: List<OverviewItem>, force: Boolean, refreshUser: Boolean = false) {
        batches++
        _uiState.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            try {
                coroutineScope {
                    if (OverviewItem.Electricity in items) launchFor(modules, Builtin.Electricity) { loadElectricity(force) }
                    if (OverviewItem.Card in items) launchFor(modules, Builtin.Card) { loadCard(force) }
                    if (refreshUser) launch { refreshUser() }
                }
            } finally {
                if (--batches == 0) _uiState.update { it.copy(loading = false) }
            }
        }
    }

    private fun clearPreviousRoom(room: String) {
        _uiState.update {
            it.copy(
                roomNo = room, electricityAvailable = false, remainingKwh = 0.0, yesterdayUsage = null,
                powerDate = "", estimatedDays = null, electricityError = null,
            )
        }
    }

    private suspend fun loadElectricity(force: Boolean) {
        val generation = ++electricityGeneration
        // The module may have been disabled during admission. Bind only after migration.
        val room = readOnIo(ServiceLocator::electricityRepository) { readRoomNo() }
        fun isCurrent() = generation == electricityGeneration && room == ServiceLocator.electricityRoom
        if (!isCurrent()) return
        if (_uiState.value.roomNo != room) clearPreviousRoom(room)
        // 秒开：先渲染本地缓存，避免概览卡先显示「暂无用电数据」
        if (!_uiState.value.electricityAvailable) {
            runCatching { readOnIo(ServiceLocator::electricityRepository) { load(forceRefresh = false, localOnly = true) } }
                .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
                .onSuccess { data ->
                    if (data.available && data.roomId == room && isCurrent()) {
                        _uiState.update {
                            it.copy(
                                roomNo = room,
                                electricityAvailable = true,
                                remainingKwh = data.remainingKwh,
                                yesterdayUsage = data.yesterdayUsage,
                                powerDate = data.updatedAt,
                                estimatedDays = data.estimatedDays,
                                electricityError = null,
                            )
                        }
                    }
                }
        }
        runCatching { readOnIo(ServiceLocator::electricityRepository) { load(force) } }
            .onSuccess { data ->
                if (!isCurrent() || (data.available && data.roomId != room)) return@onSuccess
                _uiState.update {
                    it.copy(
                        roomNo = room,
                        electricityAvailable = data.available,
                        remainingKwh = data.remainingKwh,
                        yesterdayUsage = data.yesterdayUsage,
                        powerDate = data.updatedAt,
                        estimatedDays = data.estimatedDays,
                        electricityError = if (data.available) null else data.message,
                    )
                }
            }
            .onFailure { error ->
                if (error is kotlinx.coroutines.CancellationException) throw error
                if (!isCurrent()) return@onFailure
                _uiState.update {
                    it.copy(
                        roomNo = room,
                        electricityAvailable = false,
                        electricityError = ErrorMessages.friendly(error) ?: "用电数据加载失败",
                    )
                }
            }
    }

    private suspend fun loadCard(force: Boolean) {
        runCatching { readOnIo(ServiceLocator::cardRepository) { load(force, overview = true) } }
            .onSuccess { data ->
                _uiState.update {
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
            .onFailure { error ->
                if (error is kotlinx.coroutines.CancellationException) throw error
                _uiState.update {
                    it.copy(
                        cardAvailable = false,
                        cardError = ErrorMessages.friendly(error) ?: "校园卡加载失败",
                    )
                }
            }
    }

    private suspend fun refreshUser() {
        runCatching { readOnIo(ServiceLocator::authRepository) { refreshUser(accountGeneration) } }
            .onSuccess { user ->
                _uiState.update { it.copy(userName = user.userName, loginName = user.loginName) }
            }
            .onFailure { error ->
                if (error is kotlinx.coroutines.CancellationException) throw error
                _uiState.update {
                    it.copy(error = ErrorMessages.friendly(error) ?: "用户信息刷新失败")
                }
            }
    }
}
