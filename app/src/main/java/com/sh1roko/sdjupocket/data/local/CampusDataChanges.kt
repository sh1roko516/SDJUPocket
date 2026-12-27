package com.sh1roko.sdjupocket.data.local

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/** Invalidation only. No private state leaves the store in this signal. */
internal object CampusDataChanges {
    private val changed = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val events = changed.asSharedFlow()
    private val serial = java.util.concurrent.atomic.AtomicLong()
    val revision: Long get() = serial.get()

    fun notifyChanged() {
        serial.incrementAndGet()
        changed.tryEmit(Unit)
    }
}
