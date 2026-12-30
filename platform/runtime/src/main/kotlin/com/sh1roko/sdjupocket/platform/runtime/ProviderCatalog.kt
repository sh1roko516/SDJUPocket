package com.sh1roko.sdjupocket.platform.runtime

import com.sh1roko.sdjupocket.platform.api.ProviderPlan
import com.sh1roko.sdjupocket.platform.api.ProviderValue
import java.util.Collections

/** Explicit alternatives for one capability. Display order never determines the selected provider. */
class ProviderCatalog<K : Any, P : Any>(registrations: List<Entry<K, P>>) {
    data class Entry<K : Any, P : Any>(val id: K, val provider: P, val unavailable: String? = null)

    val entries: List<Entry<K, P>> = Collections.unmodifiableList(ArrayList(registrations))
    private val byId = entries.associateBy { it.id }

    init {
        require(entries.isNotEmpty()) { "需要至少一个数据源" }
        require(byId.size == entries.size) { "数据源标识重复" }
        require(entries.none { it.unavailable?.isBlank() == true }) { "数据源不可用时须说明原因" }
    }

    operator fun get(id: K): Entry<K, P>? = byId[id]

    /** Resolve the entire selection before the caller starts reading any provider. */
    fun resolve(plan: ProviderPlan<K>): List<ProviderValue<K, P>> =
        plan.order.map { ProviderValue(it, requireAvailable(it)) }

    fun requireAvailable(id: K): P {
        val entry = requireNotNull(byId[id]) { "找不到所选数据源，请重新选择" }
        entry.unavailable?.let { throw IllegalArgumentException(it) }
        return entry.provider
    }
}
