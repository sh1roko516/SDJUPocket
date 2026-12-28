package com.sh1roko.sdjupocket.ui.viewmodel

import com.sh1roko.sdjupocket.contracts.academic.AcademicError
import com.sh1roko.sdjupocket.contracts.academic.AcademicOrigin
import com.sh1roko.sdjupocket.contracts.academic.AcademicSnapshot
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal class AcademicState<T>(
    val data: T? = null,
    val loading: Boolean = false,
    val updated: String? = null,
    val error: String? = null,
    val fetchedAt: Long = 0,
) {
    fun needsRefresh(): Boolean = !loading &&
        (data == null || error != null || System.currentTimeMillis() - fetchedAt !in 0L..60_000L)
}

/** Window-local, main-thread state. The account reader owns cross-window request sharing. */
internal class AcademicColumn<T : Any>(
    private val current: () -> Boolean,
    revisions: () -> StateFlow<Long>,
    private val launch: (suspend CoroutineScope.() -> Unit) -> Job,
    private val read: suspend (
        version: Long, localOnly: Boolean, onCached: (AcademicSnapshot<T>) -> Unit,
    ) -> AcademicSnapshot<T>?,
) {
    private val changes by lazy(revisions)
    private val mutable = MutableStateFlow(AcademicState<T>())
    val state = mutable.asStateFlow()
    private var seen: Long? = null
    private var request: Job? = null

    /** Observe only while this column is in use. A restore wins without another online read. */
    suspend fun observe(automatic: Boolean = true) {
        if (!current()) return
        val restored = seen != null && seen != changes.value
        if (!restored && automatic && state.value.needsRefresh()) refresh()
        changes.collect { revision ->
            if (seen != null && seen != revision) start(localOnly = true)
        }
    }

    fun refresh() = start(localOnly = false)

    private fun start(localOnly: Boolean) {
        if (!current()) return
        val version = changes.value
        if (seen == version && state.value.loading) return
        val previous = state.value.takeIf { seen == version }
        seen = version
        request?.cancel()
        fun valid() = current() && version == changes.value
        mutable.value = AcademicState(previous?.data, loading = true, updated = previous?.updated, fetchedAt = previous?.fetchedAt ?: 0)
        request = launch {
            try {
                if (!valid()) return@launch
                val result = read(version, localOnly) { cached ->
                    if (valid() && (previous == null || cached.data !== previous.data || cached.fetchedAt != previous.fetchedAt)) {
                        mutable.value = cached.display(loading = true)
                    }
                } ?: throw AcademicError("暂无本地记录")
                if (valid()) mutable.value = result.display(loading = false)
            } catch (cancelled: CancellationException) {
                if (valid()) finish(null)
                throw cancelled
            } catch (failure: Exception) {
                if (valid()) finish(when (failure) {
                    is AcademicError -> failure.notice
                    is IOException -> "无法连接教务系统，请检查网络后重试"
                    else -> "教务数据格式异常，暂时无法显示"
                })
            } finally {
                // Manual refresh includes authorized offscreen cards with no active observer.
                // Leave seen unchanged so the next observer still reads the restored snapshot.
                if (seen == version && changes.value != version) mutable.value = AcademicState()
            }
        }
    }

    private fun finish(error: String?) {
        val last = state.value
        mutable.value = AcademicState(last.data, updated = last.updated, error = error, fetchedAt = last.fetchedAt)
    }

    private fun AcademicSnapshot<T>.display(loading: Boolean): AcademicState<T> {
        val updated = format.format(Instant.ofEpochMilli(fetchedAt).atZone(ZoneId.systemDefault()))
        val warning = if (!loading && origin == AcademicOrigin.UNSAVED) "已更新，但未能保存到本机，请检查存储空间" else null
        return AcademicState(data, loading, updated, warning, fetchedAt)
    }

    private companion object {
        val format: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
    }
}
