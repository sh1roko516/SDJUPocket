package com.sh1roko.sdjupocket.di

import com.sh1roko.sdjupocket.data.session.AccountLifetime
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleStore
import com.sh1roko.sdjupocket.platform.api.Offer
import com.sh1roko.sdjupocket.platform.runtime.ModuleRuntime
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * One lazy graph per campus login, module activation and optional source revision, shared across windows.
 * Capture the binding when the consumer is created, not after dispatching the first request.
 */
internal class AccountServices<T : Any>(
    private val accounts: AccountLifetime,
    private val modules: ModuleStore,
    private val module: Builtin,
    private val offer: Offer<T>,
    private val revisions: StateFlow<*>? = null,
    private val create: (checkCurrent: () -> Unit) -> ModuleRuntime,
) {
    private val active = AtomicReference<Binding?>()

    @Synchronized fun current() = active.get()?.takeIf { it.current() } ?: Binding().also { active.set(it) }

    inner class Binding internal constructor() {
        private val generation = accounts.generation
        private val activation = modules.current.activation(module)
        private val revision = revisions?.value

        fun boundTo(source: Any) = revision === source

        /** A window may first request its model after another window has replaced the login or module. */
        fun boundTo(source: Any, expectedGeneration: Long, expectedActivation: Any) =
            boundTo(source) && generation == expectedGeneration && activation === expectedActivation

        fun current() = accounts.generation == generation && revision == revisions?.value && modules.current.let {
            it.enabled(module) && it.activation(module) === activation
        }

        private fun checkCurrent() {
            if (!current()) throw CancellationException("账号、模块或来源已切换")
        }

        private val graph by lazy {
            checkCurrent()
            val parent = accounts.scope(generation).coroutineContext.job
            val runtime = create(::checkCurrent)
            val handle = runtime.app.child()
            val lifetime = SupervisorJob(parent)
            val subscription = modules.watch(module) { lifetime.cancel() }
            if (revisions != null) {
                CoroutineScope(Dispatchers.Default + lifetime).launch {
                    revisions.first { it != revision }
                    lifetime.cancel()
                }
            }
            lifetime.invokeOnCompletion {
                subscription.close()
                active.compareAndSet(this, null)
                CoroutineScope(Dispatchers.Default).launch { runtime.app.close() }
            }
            // Registration can race a full off/on cycle.
            if (!current()) lifetime.cancel()
            handle to lifetime
        }

        suspend fun <R> read(block: suspend T.() -> R): R = coroutineScope {
            checkCurrent()
            val (handle, lifetime) = withContext(Dispatchers.IO) { graph }
            val request = coroutineContext.job
            val stop = lifetime.invokeOnCompletion { request.cancel() }
            try {
                checkCurrent()
                val reader = withContext(Dispatchers.IO) { handle.service(module.id, offer) }
                checkCurrent()
                reader.block()
            } finally {
                stop.dispose()
                ensureActive()
                checkCurrent()
            }
        }
    }
}
