package com.sh1roko.sdjupocket.features.notice

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sh1roko.sdjupocket.contracts.notice.NoticeCategory
import com.sh1roko.sdjupocket.contracts.notice.NoticeError
import com.sh1roko.sdjupocket.contracts.notice.NoticeIndexStore
import com.sh1roko.sdjupocket.contracts.notice.NoticeList
import com.sh1roko.sdjupocket.contracts.notice.NoticeListChanged
import com.sh1roko.sdjupocket.contracts.notice.NoticeReaderService
import com.sh1roko.sdjupocket.contracts.notice.NoticeSections
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class NoticeViewModel(
    internal val reader: NoticeReaderService,
    internal val sections: NoticeSections,
    private val onClose: () -> Unit = {},
) : ViewModel() {
    internal val feed = NoticeFeed(reader, viewModelScope, sections.categories.first())

    override fun onCleared() = onClose()
}

internal data class NoticeState(
    val category: NoticeCategory = NoticeCategory.School,
    val list: NoticeList? = null,
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val warning: String? = null,
    val offerWebsite: Boolean = false,
)

/** Driven by one UI scope. A provider may ignore cancellation or return late after switching back. */
internal class NoticeFeed(
    private val reader: NoticeReaderService,
    private val scope: CoroutineScope,
    initial: NoticeCategory = NoticeCategory.School,
) {
    private val state = MutableStateFlow(NoticeState(initial))
    val ui = state.asStateFlow()
    private var job: Job? = null
    private var revision = 0L

    fun open(category: NoticeCategory) = start(category, more = false, reopen = true)

    fun load(category: NoticeCategory, more: Boolean = false) = start(category, more, reopen = false)

    private fun start(category: NoticeCategory, more: Boolean, reopen: Boolean) {
        val current = state.value
        val discardTail = reopen && (current.list?.items?.size ?: 0) > NoticeIndexStore.MAX_ITEMS
        val previous = current.list.takeIf { current.category == category && !discardTail }
        if ((more && previous?.next == null) || (current.loading && current.category == category && !discardTail)) return
        val request = ++revision
        job?.cancel()
        state.value = NoticeState(category, previous, loading = true, loadingMore = more)
        job = scope.launch {
            // StateFlow conflates equal lists, but pagination requires the exact published instance.
            var displayed = previous
            try {
                if (previous == null || reopen) {
                    val cached = reader.snapshot(category)
                    ensureActive()
                    if (request != revision) return@launch
                    displayed = cached ?: previous
                    state.value = state.value.copy(list = displayed)
                }
                val fresh = try {
                    reader.refresh(category, if (more) previous else null)
                } catch (changed: NoticeListChanged) {
                    val latest = reader.snapshot(category) ?: throw changed
                    ensureActive()
                    if (request == revision) {
                        state.value = NoticeState(category, latest, warning = "列表已更新，已显示最新通知")
                    }
                    return@launch
                }
                ensureActive()
                if (request != revision) return@launch
                val warning = when {
                    fresh.saved -> null
                    fresh.list.items.size > NoticeIndexStore.MAX_ITEMS -> "每个栏目最多离线保存 ${NoticeIndexStore.MAX_ITEMS} 条标题"
                    else -> "本次列表未能保存到本机"
                }
                state.value = NoticeState(category, fresh.list, warning = warning)
            } catch (e: CancellationException) {
                if (request == revision) state.value = NoticeState(category)
                throw e
            } catch (e: Exception) {
                ensureActive()
                if (request == revision) state.value = state.value.copy(
                    list = displayed, loading = false, loadingMore = false,
                    offerWebsite = true,
                    warning = (e as? NoticeError)?.reason ?: "暂时无法更新，请检查网络后重试",
                )
            }
        }
    }
}
