package com.sh1roko.sdjupocket.platform.runtime

import com.sh1roko.sdjupocket.platform.api.Descriptor
import com.sh1roko.sdjupocket.platform.api.Inputs
import com.sh1roko.sdjupocket.platform.api.Need
import com.sh1roko.sdjupocket.platform.api.Offer
import com.sh1roko.sdjupocket.platform.api.Outputs

/** Construction-only access. Even a retained Inputs reference loses its bindings after create. */
internal class InputWindow(
    private val descriptor: Descriptor,
    private val values: MutableMap<Need<*>, Any>,
) : Inputs {
    private var open = true

    @Synchronized
    override fun <T : Any> required(need: Need<T>): T {
        check(open && need in descriptor.requires)
        return need.key.type.javaObjectType.cast(values.getValue(need))
    }

    @Synchronized
    override fun <T : Any> optional(need: Need<T>): T? {
        check(open && need in descriptor.optional)
        return values[need]?.let { need.key.type.javaObjectType.cast(it) }
    }

    @Synchronized
    fun close() {
        open = false
        values.clear()
    }
}

internal class OutputWindow(private val descriptor: Descriptor) : Outputs {
    private val values = mutableMapOf<Offer<*>, Any>()
    private var open = true

    @Synchronized
    override fun <T : Any> bind(offer: Offer<T>, value: T) {
        check(open && offer in descriptor.provides && offer !in values)
        require(offer.key.type.isInstance(value))
        values[offer] = value
    }

    @Synchronized
    fun finish(): Map<Offer<*>, Any> {
        check(values.size == descriptor.provides.size)
        open = false
        return values.toMap()
    }

    @Synchronized
    fun close() {
        open = false
        values.clear()
    }
}
