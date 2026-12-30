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
    val sourceHint: String? = null,
) {
    fun needsRefresh(): Boolean = !loading &&
        (data == null || error != null || System.currentTimeMillis() - fetchedAt !in 0L..60_000L)
}

/** Window-local, main-thread state. The account reader owns cross-window request sharing. */
internal class AcademicColumn<T : Any>(
    private val current: () -> Boolean,
    revisions: () -> StateFlow<Long>,
    private val launch: (suspend CoroutineScope.() -> Unit) -> Job,
    project: ((StateFlow<AcademicState<T>>) -> StateFlow<AcademicState<T>>)? = null,
    private val read: suspend (
        version: Long, localOnly: Boolean, onlineAllowed: () -> Boolean, onCached: (AcademicSnapshot<T>) -> Unit,
    ) -> AcademicSnapshot<T>?,
) {
    private val changes by lazy(revisions)
    private val mutable = MutableStateFlow(AcademicState<T>())
    // A view-only layer may fill an empty column. Refresh policy must use the original snapshot.
    val original = mutable.asStateFlow()
    val state = project?.invoke(original) ?: original
    private var seen: Long? = null
    private class Request(var direct: (() -> Boolean)?) {
        var job: Job? = null
    }
    private var request: Request? = null
    private val observers = mutableMapOf<Any, () -> Boolean>()
    private var interrupted = false
    private val rejected = MutableStateFlow(0L)
    val recheck = rejected.asStateFlow()

    /** A plugin-only load lasts while at least one visible projection can still read this column. */
    suspend fun observe(automatic: Boolean = true, allowed: (() -> Boolean)? = null) {
        if (!current() || allowed?.invoke() == false) return
        val observer = Any()
        observers[observer] = allowed ?: always
        if (allowed == null) request?.direct = always
        try {
            val restored = seen != null && seen != changes.value
            if (!restored && (automatic || interrupted) && mutable.value.needsRefresh()) {
                start(localOnly = false, direct = if (allowed == null) always else null)
            }
            changes.collect { revision ->
                if (seen != null && seen != revision) start(localOnly = true, direct = always)
            }
        } finally {
            observers.remove(observer)
            val pending = request
            if (pending != null && pending.direct == null && observers.isEmpty()) {
                // Retire before cancelling. A newly visible card may start again in the same frame.
                request = null
                interrupted = true
                finish(null)
                pending.job?.cancel()
            }
        }
    }

    fun refresh() = refreshIf(always)
    fun refreshIf(allowed: () -> Boolean) {
        if (allowed()) start(localOnly = false, direct = allowed)
    }

    private fun start(localOnly: Boolean, direct: (() -> Boolean)?) {
        if (!current()) return
        val version = changes.value
        if (seen == version && mutable.value.loading) {
            if (direct != null && request?.direct == null) request?.direct = direct
            return
        }
        val previous = mutable.value.takeIf { seen == version }
        seen = version
        interrupted = false
        val old = request
        val call = Request(direct)
        request = call
        old?.job?.cancel()
        fun valid() = request === call && current() && version == changes.value
        var rejectedAccess = false
        fun permitted(): Boolean {
            if (!valid()) return false
            val allowed = call.direct?.invoke() == true || observers.values.any { it() }
            if (!allowed) rejectedAccess = true
            return allowed
        }
        mutable.value = AcademicState(previous?.data, loading = true, updated = previous?.updated, fetchedAt = previous?.fetchedAt ?: 0)
        call.job = launch {
            try {
                if (!valid()) return@launch
                val result = read(version, localOnly, ::permitted) { cached ->
                    if (valid() && (previous == null || cached.data !== previous.data || cached.fetchedAt != previous.fetchedAt)) {
                        mutable.value = cached.display(loading = true)
                    }
                } ?: throw AcademicError("暂无本地记录")
                if (valid()) mutable.value = result.display(loading = false)
            } catch (cancelled: CancellationException) {
                if (valid()) {
                    interrupted = true
                    finish(previous?.error)
                }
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
                if (request === call) {
                    request = null
                    if (changes.value != version) mutable.value = AcademicState()
                    else if (rejectedAccess && observers.isNotEmpty()) rejected.value++
                }
            }
        }
    }

    private fun finish(error: String?) {
        val last = mutable.value
        mutable.value = AcademicState(last.data, updated = last.updated, error = error, fetchedAt = last.fetchedAt)
    }

    private fun AcademicSnapshot<T>.display(loading: Boolean): AcademicState<T> {
        val updated = format.format(Instant.ofEpochMilli(fetchedAt).atZone(ZoneId.systemDefault()))
        val warning = if (!loading && origin == AcademicOrigin.UNSAVED) "已更新，但未能保存到本机，请检查存储空间" else null
        return AcademicState(data, loading, updated, warning, fetchedAt)
    }

    private companion object {
        val always: () -> Boolean = { true }
        val format: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
    }
}
