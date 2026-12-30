package com.sh1roko.sdjupocket.modules

import com.sh1roko.sdjupocket.platform.runtime.ProviderCatalog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** A candidate for one typed capability. Eligibility checks are synchronous snapshots, never requests. */
internal class ReadSource<K : Any, V : Any>(
    val id: String,
    val eligible: () -> Boolean = { true },
    val read: suspend (K) -> V,
)

/**
 * One instance belongs to one account activation and capability. Never persist this cache.
 * Selection is explicit: a missing or revoked choice cannot silently fall back to another provider.
 */
internal class SourceSelection<K : Any, V : Any>(
    candidates: List<ReadSource<K, V>>,
    private val defaultId: String,
    savedId: String? = null,
    private val fixed: Boolean = false,
) : AutoCloseable {
    private val sources = ProviderCatalog(candidates.map { ProviderCatalog.Entry(it.id, it) })
    private val lock = Any()
    private val cache = mutableMapOf<Pair<String, K>, V>()
    private var selected = if (fixed) defaultId else savedId ?: defaultId
    private var attempt = 0L
    private var activation = 0L
    private var closed = false

    init {
        require(sources.entries.none { it.id.isBlank() })
        require(sources[defaultId] != null)
    }

    val selectedId get() = synchronized(lock) { selected }
    val choices get() = synchronized(lock) {
        if (closed || fixed) emptyList()
        else sources.entries.filter { it.provider.eligible() }.map { it.id }.takeIf { it.size > 1 }.orEmpty()
    }

    private fun available(id: String): ReadSource<K, V> {
        if (closed) throw CancellationException("已退出当前账号")
        return sources[id]?.provider?.takeIf { it.eligible() } ?: error("所选来源不可用")
    }

    /** Validate with a real read. A newer selection, logout or cancellation wins over a late result. */
    suspend fun select(id: String, probe: K) {
        currentCoroutineContext().ensureActive()
        val (source, request) = synchronized(lock) {
            require(!fixed || id == defaultId) { "受保护的来源不能替换" }
            available(id) to ++attempt
        }
        val value = source.read(probe)
        val context = currentCoroutineContext()
        synchronized(lock) {
            context.ensureActive()
            if (request != attempt) throw CancellationException("来源选择已更新")
            available(id)
            selected = id
            activation++
            cache[id to probe] = value
        }
    }

    suspend fun read(key: K): V {
        currentCoroutineContext().ensureActive()
        val (source, generation) = synchronized(lock) {
            val source = available(selected)
            cache[selected to key]?.let { return it }
            source to activation
        }
        val value = source.read(key)
        val context = currentCoroutineContext()
        synchronized(lock) {
            context.ensureActive()
            if (generation != activation) throw CancellationException("已切换来源")
            available(source.id)
            cache[source.id to key] = value
        }
        return value
    }

    override fun close() = synchronized(lock) {
        closed = true
        cache.clear()
    }
}
