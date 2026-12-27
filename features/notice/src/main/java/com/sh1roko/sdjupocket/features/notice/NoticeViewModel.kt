package com.sh1roko.sdjupocket.features.notice

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sh1roko.sdjupocket.contracts.notice.NoticeCategory
import com.sh1roko.sdjupocket.contracts.notice.NoticeError
import com.sh1roko.sdjupocket.contracts.notice.NoticeList
import com.sh1roko.sdjupocket.contracts.notice.NoticeReaderService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class NoticeViewModel(
    internal val reader: NoticeReaderService,
    private val onClose: () -> Unit = {},
) : ViewModel() {
    internal val feed = NoticeFeed(reader, viewModelScope)

    override fun onCleared() = onClose()
}

internal data class NoticeState(
    val category: NoticeCategory = NoticeCategory.School,
    val list: NoticeList? = null,
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val warning: String? = null,
)

/** Driven by one UI scope. A provider may ignore cancellation or return late after switching back. */
internal class NoticeFeed(private val reader: NoticeReaderService, private val scope: CoroutineScope) {
    private val state = MutableStateFlow(NoticeState())
    val ui = state.asStateFlow()
    private var job: Job? = null
    private var revision = 0L

    fun load(category: NoticeCategory, more: Boolean = false) {
        val current = state.value
        val previous = current.list.takeIf { current.category == category }
        if ((more && previous?.next == null) || (current.loading && current.category == category)) return
        val request = ++revision
        job?.cancel()
        state.value = NoticeState(category, previous, loading = true, loadingMore = more)
        job = scope.launch {
            try {
                if (previous == null) {
                    val cached = reader.snapshot(category)
                    ensureActive()
                    if (request != revision) return@launch
                    state.value = state.value.copy(list = cached)
                }
                val fresh = reader.refresh(category, if (more) previous else null)
                ensureActive()
                if (request != revision) return@launch
                val warning = when {
                    fresh.saved -> null
                    fresh.list.items.size > MAX_CACHED_ITEMS -> "本机仅保留前 500 条以内的完整分页"
                    else -> "本次列表未能保存到本机"
                }
                state.value = NoticeState(category, fresh.list, warning = warning)
            } catch (e: CancellationException) {
                if (request == revision) state.value = NoticeState(category)
                throw e
            } catch (e: Exception) {
                ensureActive()
                if (request == revision) state.value = state.value.copy(
                    loading = false, loadingMore = false,
                    warning = (e as? NoticeError)?.reason ?: "暂时无法更新，请检查网络后重试",
                )
            }
        }
    }
}
