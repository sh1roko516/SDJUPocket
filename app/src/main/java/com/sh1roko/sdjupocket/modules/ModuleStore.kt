package com.sh1roko.sdjupocket.modules

import android.content.Context
import android.util.AtomicFile
import com.sh1roko.sdjupocket.data.local.CampusDataChanges
import com.sh1roko.sdjupocket.data.runtime.ElectricityRenewalScheduler
import com.sh1roko.sdjupocket.school.SchoolServices
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Installation-wide preferences. No accounts, capabilities or user data are stored here. */
internal class ModuleStore internal constructor(
    initial: ModuleSnapshot,
    private val persist: (Set<String>) -> Unit,
    private val refresh: (ModuleSnapshot, ModuleSnapshot) -> Unit = { _, _ -> },
) {
    private val transitions = Mutex()
    private val lock = Any()
    private class Subscription(val owner: Builtin, val stop: () -> Unit)
    private val subscriptions = mutableSetOf<Subscription>()
    private val published = MutableStateFlow(initial)
    val state = published.asStateFlow()
    @Volatile var current = initial
        private set

    /** Serialize only the last local publication step. Never call a service or suspend under this lock. */
    fun <T> withSnapshot(block: (ModuleSnapshot) -> T): T = synchronized(lock) { block(current) }

    /** Capture before dispatching a callback. Reject a late result even after disable and re-enable. */
    fun admission(module: Builtin): Admission? = withSnapshot {
        if (it.enabled(module)) Admission(this, module, it.activation(module)) else null
    }

    internal class Admission(private val store: ModuleStore, private val module: Builtin, private val activation: Any) {
        fun <T> commit(block: () -> T): T = store.withSnapshot {
            if (it.activation(module) !== activation) throw kotlinx.coroutines.CancellationException("模块配置已变更")
            block()
        }
    }

    /** Subscriptions are for one activation only. A re-enabled service starts with fresh handles. */
    fun watch(module: Builtin, onStop: () -> Unit): AutoCloseable {
        val entry = Subscription(module, onStop)
        val accepted = withSnapshot { it.enabled(module) && subscriptions.add(entry) }
        if (!accepted) onStop()
        return AutoCloseable { synchronized(lock) { subscriptions.remove(entry) } }
    }

    suspend fun setEnabled(module: Builtin, enabled: Boolean, expected: ModuleSnapshot): Boolean =
        withContext(Dispatchers.IO) {
            transitions.withLock {
                if (expected !== current || module == Builtin.Host || !expected.supported(module)) return@withLock false
                val next = expected.changed(module, enabled)
                if (expected.disabled == next.disabled) return@withLock true
                withContext(NonCancellable) change@{
                    // Persist the intent before retiring any services. On restart the same snapshot
                    // gates screens, widget loads, and the host's idempotent scheduler installation.
                    try {
                        persist(next.disabled)
                    } catch (_: IOException) {
                        return@change false
                    }
                    publish(expected, next)
                }
            }
        }

    /** School selection shares the same transition queue as preference changes, without a disk write. */
    internal suspend fun selectSchool(
        services: SchoolServices,
        move: () -> Boolean,
        announce: () -> Unit,
    ): Boolean = withContext(Dispatchers.IO) {
        transitions.withLock {
            val before = current
            val next = ModuleSnapshot(before.disabled, before, services)
            withContext(NonCancellable) { publish(before, next, move, announce) }
        }
    }

    private fun publish(
        before: ModuleSnapshot,
        next: ModuleSnapshot,
        move: () -> Boolean = { true },
        announce: () -> Unit = {},
    ): Boolean {
        // Lock order matches account operations. Never run a flow observer under either lock.
        val retired = synchronized(lock) {
            if (!move()) return false
            current = next
            subscriptions.filter { before.activation(it.owner) !== next.activation(it.owner) }
                .sortedByDescending { it.owner.requires.size }
                .also { subscriptions.removeAll(it.toSet()) }
        }
        announce()
        for (listener in retired) {
            try {
                listener.stop()
            } catch (_: Exception) {
                // Failed cleanup cannot retain admission or block other subscribers.
            }
        }
        published.value = next
        try {
            refresh(before, next)
        } catch (_: Exception) {
            // Admission has changed. The next process start reconciles system tasks.
            android.util.Log.w("Modules", "Background refresh deferred")
        }
        return true
    }

    companion object {
        @Volatile private var instance: ModuleStore? = null
        fun get(context: Context): ModuleStore = instance ?: synchronized(this) {
            instance ?: create(context.applicationContext).also { instance = it }
        }

        private fun create(context: Context): ModuleStore {
            val file = AtomicFile(File(context.filesDir, "builtin-modules.v1"))
            val initial = load({ file.baseFile.exists() }) {
                file.openRead().use { input ->
                    require(input.channel.size() <= MAX_BYTES)
                    input.readBytes()
                }
            }
            return ModuleStore(initial, persist = { ids ->
                val output = file.startWrite()
                try {
                    output.write(encode(ids).toByteArray())
                    file.finishWrite(output)
                } catch (failure: Throwable) {
                    file.failWrite(output)
                    throw failure
                }
            }) { before, after ->
                CampusDataChanges.notifyChanged()
                if (before.enabled(Builtin.Electricity) != after.enabled(Builtin.Electricity)) {
                    ElectricityRenewalScheduler.refresh(context)
                }
            }
        }

        // v1 is ASCII, with two framing lines and at most 80 bytes per identifier.
        private const val MAX_BYTES = 16 * 1024

        internal fun load(exists: () -> Boolean, read: () -> ByteArray): ModuleSnapshot = try {
            val bytes = read()
            require(bytes.size <= MAX_BYTES)
            decode(bytes.decodeToString(throwOnInvalidSequence = true))
        } catch (_: FileNotFoundException) {
            if (exists()) recovery() else ModuleSnapshot()
        } catch (_: IOException) {
            recovery()
        } catch (_: IllegalArgumentException) {
            recovery()
        }

        internal fun encode(ids: Set<String>) = (listOf("v1") + ids.sorted() + "end").joinToString("\n")

        internal fun decode(raw: String): ModuleSnapshot {
            require(raw.length <= MAX_BYTES)
            val parts = raw.lines()
            require(parts.size in 2..(128 + Builtin.entries.size) && parts.first() == "v1" && parts.last() == "end")
            val ids = parts.drop(1).dropLast(1)
            require(ids.all { it.matches(Regex("[a-z0-9._-]{1,80}")) && it != Builtin.Host.id })
            require(ids.size == ids.toSet().size)
            require(ids.count { id -> Builtin.entries.none { it.id == id } } <= 126)
            return ModuleSnapshot(ids.toSet())
        }

        private fun recovery() = ModuleSnapshot(Builtin.entries.filterNot { it == Builtin.Host }.map { it.id }.toSet())
    }
}
