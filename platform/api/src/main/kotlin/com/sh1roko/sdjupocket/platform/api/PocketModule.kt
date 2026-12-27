package com.sh1roko.sdjupocket.platform.api

import kotlin.reflect.KClass

data class Version(val major: Int, val minor: Int, val patch: Int) : Comparable<Version> {
    init { require(major >= 0 && minor >= 0 && patch >= 0) }

    override fun compareTo(other: Version): Int =
        compareValuesBy(this, other, Version::major, Version::minor, Version::patch)
}

/** Inclusive lower bound and exclusive upper bound for one capability. */
data class VersionRange(val from: Version, val untilExclusive: Version) {
    init { require(from < untilExclusive) }
    operator fun contains(version: Version): Boolean = version >= from && version < untilExclusive
}

/** A stable name plus a non-generic interface. Use distinct interfaces for different payloads. */
data class Key<T : Any>(val id: String, val type: KClass<T>)
data class Offer<T : Any>(val key: Key<T>, val version: Version)
data class Need<T : Any>(val key: Key<T>, val range: VersionRange)

/** A session may consume services from its own scope or an ancestor. */
enum class Scope { APP, ACCOUNT, INSTANCE }

/** Pure metadata. Permissions are reserved declarations, not grants. */
data class Descriptor(
    val id: String,
    val version: Version,
    val scope: Scope,
    val provides: List<Offer<*>> = emptyList(),
    val requires: List<Need<*>> = emptyList(),
    val optional: List<Need<*>> = emptyList(),
    val permissions: Set<String> = emptySet(),
)

/** Valid only during create. Pass the resulting services to the consumer's constructor. */
interface Inputs {
    fun <T : Any> required(need: Need<T>): T
    fun <T : Any> optional(need: Need<T>): T?
}

/** Valid only during start. Every declared service must be bound exactly once. */
interface Outputs {
    fun <T : Any> bind(offer: Offer<T>, value: T)
}

/** Trusted built-in module. Reading the descriptor and constructing the session must not perform I/O. */
interface PocketModule {
    val descriptor: Descriptor
    fun create(inputs: Inputs): ModuleSession
}

interface ModuleSession {
    /** Acquire resources cooperatively. Bindings become visible together after successful return. */
    suspend fun start(outputs: Outputs)

    /** Release even partially acquired resources. Must be idempotent and support cancellation. */
    suspend fun stop()
}
