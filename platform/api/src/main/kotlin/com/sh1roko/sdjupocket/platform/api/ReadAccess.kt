package com.sh1roko.sdjupocket.platform.api

/**
 * A read is bound to one capability and one lifetime. The host checks the identity of the
 * captured grant/session, not just a boolean that could become true again after reactivation.
 * A producer only supplies its projection. No credential or data source is stored here.
 */
class ReadAccess<C : Any>(
    val capability: C,
    private val valid: () -> Boolean,
) {
    fun current(): Boolean = valid()

    /** Bind additional constraints such as the current account link or cache revision. */
    fun restrictedTo(condition: () -> Boolean): ReadAccess<C> =
        ReadAccess(capability) { current() && condition() }

    /** For streams, check each publication, including the last value retained by a UI. */
    fun <T : Any> capture(value: T): ReadSnapshot<C, T>? =
        if (current()) ReadSnapshot(this, value) else null

    /** Skip denied reads. Recheck after suspension. Never turn cancellation into a data value. */
    suspend fun <T : Any> read(load: suspend () -> T?): ReadSnapshot<C, T>? {
        if (!current()) return null
        return load()?.let { capture(it) }
    }
}

/** Check again at consumption. Snapshots are transient and must never be serialized. */
class ReadSnapshot<C : Any, T : Any> internal constructor(
    private val access: ReadAccess<C>,
    private val value: T,
) {
    fun valueFor(capability: C): T? = value.takeIf { access.capability == capability && access.current() }
}
