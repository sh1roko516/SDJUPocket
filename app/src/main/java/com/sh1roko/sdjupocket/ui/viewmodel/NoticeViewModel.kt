package com.sh1roko.sdjupocket.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.sh1roko.sdjupocket.data.local.NoticeCache
import com.sh1roko.sdjupocket.data.mapping.read
import com.sh1roko.sdjupocket.data.mapping.write
import com.sh1roko.sdjupocket.data.remote.notices.*
import com.sh1roko.sdjupocket.di.ServiceLocator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class NoticeState(
    val category: NoticeCategory = NoticeCategory.School,
    val list: NoticeList? = null,
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val warning: String? = null,
)

internal class NoticeViewModel(app: Application) : AndroidViewModel(app) {
    val web = ServiceLocator.noticeWeb()
    private val cache = NoticeCache(app, web.owner)
    private val state = MutableStateFlow(NoticeState())
    val ui = state.asStateFlow()
    private var job: Job? = null

    fun load(category: NoticeCategory, more: Boolean = false) {
        val current = state.value
        val previous = current.list.takeIf { current.category == category }
        if (more && (previous?.next == null || current.loading)) return
        job?.cancel()
        state.value = NoticeState(category, previous, loading = true, loadingMore = more)
        job = viewModelScope.launch {
            try {
                if (previous == null) {
                    val cached = withContext(Dispatchers.IO) { cache.read(category) }
                    web.checkOwner()
                    state.value = state.value.copy(list = cached)
                }
                val fresh = withContext(Dispatchers.IO) {
                    val page = if (more) previous?.next else null
                    val batch = if (category == NoticeCategory.Campus) web.campus(page?.toIntOrNull() ?: 0)
                        else NoticeParser.published(web.get(page ?: category.url))
                    val list = if (more && previous != null) previous.append(batch) else batch
                    web.checkOwner()
                    list
                }
                web.checkOwner()
                state.value = NoticeState(category, fresh)
                val saved = withContext(Dispatchers.IO) {
                    web.commit { runCatching { cache.write(category, fresh) }.isSuccess }
                }
                if (!saved) state.value = state.value.copy(warning = "本次列表未能保存到本机")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                state.value = state.value.copy(loading = false, loadingMore = false,
                    warning = (e as? NoticeError)?.reason ?: "暂时无法更新，请检查网络后重试")
            }
        }
    }
}
