package com.sh1roko.sdjupocket.platform.runtime

import com.sh1roko.sdjupocket.platform.api.ModuleSession
import com.sh1roko.sdjupocket.platform.api.Need
import com.sh1roko.sdjupocket.platform.api.Offer
import com.sh1roko.sdjupocket.platform.api.PocketModule
import com.sh1roko.sdjupocket.platform.api.Scope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

enum class ModuleState { IDLE, STARTING, RUNNING, FAILED, STOPPING, QUARANTINED }

private typealias Services = Map<Offer<*>, Any>

// A module may fail with an AssertionError as well as an ordinary exception.
private fun Throwable.rethrowIfFatal() {
    if (this is VirtualMachineError || this is ThreadDeath) throw this
}

/**
 * One registry per host, one handle per scope lifetime. Only the host holds handles.
 * Discard service references when their scope closes or their module stops.
 */
class ModuleRuntime(
    modules: Collection<PocketModule>,
    private val startTimeoutMs: Long = 15_000,
    private val stopTimeoutMs: Long = 3_000,
) {
    init { require(startTimeoutMs > 0 && stopTimeoutMs > 0) }

    private val registry = Registry(modules)
    private var disabled = emptySet<String>()
    private var plan = registry.resolve(disabled)
    private val monitor = Any()
    private val transitions = Mutex()
    private val workers = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val slots = mutableMapOf<Address, Slot>()
    // A completed Deferred retains its result. Keep only the address after failed cleanup.
    private val quarantined = mutableSetOf<Address>()
    private var retiring: (Address) -> Boolean = { false }

    val app = Handle(Scope.APP, null)
    val order: List<String> get() = synchronized(monitor) { plan.order.toList() }
    val diagnostics: List<Diagnostic> get() = synchronized(monitor) {
        plan.diagnostics.map { it.copy(path = it.path.toList(), candidates = it.candidates.toList()) }
    }

    private data class Address(val owner: Handle, val id: String)
    private class Slot(val address: Address) {
        var state = ModuleState.STARTING
        var session: ModuleSession? = null
        lateinit var ready: Deferred<Services>
    }

    inner class Handle internal constructor(val scope: Scope, private val parent: Handle?) {
        internal var closed = false
        internal fun belongsTo(ancestor: Handle): Boolean = this === ancestor || parent?.belongsTo(ancestor) == true
        internal fun isClosed(): Boolean = closed || parent?.isClosed() == true
        internal fun checkOpen() = check(!isClosed()) { "Closed module scope" }

        internal fun ownerOf(id: String): Handle {
            val lifetime = registry.definitions[id]?.descriptor?.scope ?: error("Unknown module $id")
            return if (lifetime == scope) this else parent?.ownerOf(id) ?: error("No $lifetime scope for $id")
        }

        /** Account and instance handles are distinct even when the same user or page returns. */
        fun child(): Handle = synchronized(monitor) {
            checkOpen()
            Handle(when (scope) {
                Scope.APP -> Scope.ACCOUNT
                Scope.ACCOUNT -> Scope.INSTANCE
                Scope.INSTANCE -> error("Instance is a leaf")
            }, this)
        }

        fun state(id: String): ModuleState = synchronized(monitor) {
            checkOpen()
            val address = Address(ownerOf(id), id)
            if (address in quarantined) ModuleState.QUARANTINED else slots[address]?.state ?: ModuleState.IDLE
        }

        suspend fun start(id: String) { acquire(this, id) }

        suspend fun <T : Any> service(id: String, offer: Offer<T>): T {
            require(offer in registry.definitions[id]?.descriptor?.provides.orEmpty())
            return offer.key.type.javaObjectType.cast(acquire(this, id).getValue(offer))
        }

        /** Stop locally and invalidate downstream sessions. Next use explicitly starts a fresh session. */
        suspend fun stop(id: String) = transitions.withLock {
            val owner = synchronized(monitor) { checkOpen(); ownerOf(id) }
            val affected = plan.downstream(setOf(id))
            retire({ it.owner.belongsTo(owner) && it.id in affected })
        }

        /** Close this lifetime and its descendants. Ancestors and siblings keep their services. */
        suspend fun close() = transitions.withLock {
            if (isClosed()) return@withLock
            try {
                retire({ it.owner.belongsTo(this) }, before = { closed = true })
            } finally {
                if (this === app) workers.cancel()
            }
        }
    }

    /** Recompute candidates, including optional consumers and previously ambiguous capabilities. */
    suspend fun setEnabled(id: String, enabled: Boolean) = transitions.withLock {
        app.checkOpen()
        require(id in registry.definitions)
        val selection = if (enabled) disabled - id else disabled + id
        if (selection == disabled) return@withLock
        val next = registry.resolve(selection)
        val changed = registry.definitions.keys.filterTo(mutableSetOf()) {
            plan.bindings[it] != next.bindings[it]
        }
        val affected = plan.downstream(changed)
        retire({ it.id in affected }, after = {
            disabled = selection
            plan = next
        })
    }

    private fun Plan.downstream(roots: Set<String>): Set<String> {
        val affected = roots.toMutableSet()
        for (id in order) {
            if (bindings.getValue(id).values.any { it.provider in affected }) affected += id
        }
        return affected
    }

    private suspend fun acquire(handle: Handle, id: String): Services {
        currentCoroutineContext().ensureActive()
        val slot = synchronized(monitor) {
            handle.checkOpen()
            val address = Address(handle.ownerOf(id), id)
            val bindings = plan.bindings[id] ?: error("Unavailable module $id")
            check(!retiring(address)) { "Stopping module $id" }
            check(address !in quarantined) { "Quarantined module $id" }
            slots.getOrPut(address) {
                Slot(address).also { entry ->
                    entry.ready = workers.async(start = CoroutineStart.LAZY) { launchSession(entry, bindings) }
                }
            }
        }
        // The deferred belongs to the runtime, never to a page waiting for it.
        val result = slot.ready.await()
        return synchronized(monitor) {
            handle.checkOpen()
            check(slots[slot.address] === slot && slot.state == ModuleState.RUNNING)
            result
        }
    }

    private suspend fun launchSession(slot: Slot, bindings: Map<Need<*>, Binding>): Services {
        val (owner, id) = slot.address
        val (descriptor, factory) = registry.definitions.getValue(id)
        try {
            val values = mutableMapOf<Need<*>, Any>()
            for ((need, binding) in bindings) {
                try {
                    values[need] = acquire(owner, binding.provider).getValue(binding.offer)
                } catch (error: Throwable) {
                    error.rethrowIfFatal()
                    currentCoroutineContext().ensureActive()
                    if (!binding.optional) throw error
                }
            }
            val services = withTimeout(startTimeoutMs) {
                val inputs = InputWindow(descriptor, values)
                val session = try { factory.create(inputs) } finally { inputs.close() }
                slot.session = session
                val outputs = OutputWindow(descriptor)
                try {
                    session.start(outputs)
                    outputs.finish()
                } finally {
                    outputs.close()
                }
            }
            currentCoroutineContext().ensureActive()
            synchronized(monitor) {
                check(slot.state == ModuleState.STARTING)
                slot.state = ModuleState.RUNNING
            }
            return services
        } catch (error: Throwable) {
            withContext(NonCancellable) {
                var cleaned = false
                try {
                    cleaned = release(slot)
                } catch (fatal: Throwable) {
                    if (fatal !== error) fatal.addSuppressed(error)
                    throw fatal
                } finally {
                    synchronized(monitor) {
                        if (!cleaned) quarantine(slot)
                        else if (slot.state == ModuleState.STARTING) slot.state = ModuleState.FAILED
                    }
                }
            }
            throw error
        }
    }

    // Called under monitor. A late cleanup must never resurrect a closed scope.
    private fun quarantine(slot: Slot) {
        if (slots[slot.address] === slot) {
            slots.remove(slot.address)
            if (!slot.address.owner.isClosed()) quarantined += slot.address
        }
    }

    // Called by the failed starter or, after its completion, by the retiring host.
    private suspend fun release(slot: Slot): Boolean {
        val session = slot.session ?: return true
        slot.session = null
        // A cancelled starter may finish unwinding after app.close() timed out and
        // cancelled workers. Give its rollback an independent, bounded lifetime.
        val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        return try {
            val cleanup = cleanupScope.async { session.stop() }
            withTimeoutOrNull(stopTimeoutMs) { cleanup.await(); true } ?: false
        } catch (error: Throwable) {
            error.rethrowIfFatal()
            false
        } finally {
            cleanupScope.cancel()
        }
    }

    /** A transition closes admission before waiting. User code never runs under the slot monitor. */
    private suspend fun retire(
        matches: (Address) -> Boolean,
        before: () -> Unit = {},
        after: () -> Unit = {},
    ): Unit = withContext(NonCancellable) {
        val pending = synchronized(monitor) {
            before()
            retiring = matches
            val rank = plan.order.withIndex().associate { it.value to it.index }
            slots.values.filter { matches(it.address) }
                .sortedByDescending { rank.getValue(it.address.id) }
                .onEach { it.state = ModuleState.STOPPING }
        }
        var failure: Throwable? = null
        try {
            for (slot in pending) {
                val cleaned = try {
                    slot.ready.cancel()
                    val joined = withTimeoutOrNull(stopTimeoutMs) { slot.ready.join(); true } == true
                    joined && release(slot)
                } catch (error: Throwable) {
                    // Every old address must retire before the new plan can replace its rank.
                    val first = failure
                    if (first == null) failure = error
                    else if (first !== error) first.addSuppressed(error)
                    false
                }
                synchronized(monitor) {
                    if (!cleaned) quarantine(slot) else slots.remove(slot.address)
                }
            }
        } finally {
            synchronized(monitor) {
                quarantined.removeAll { it.owner.isClosed() }
                after()
                retiring = { false }
            }
        }
        if (failure != null) throw failure
    }
}
