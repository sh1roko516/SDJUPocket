package com.sh1roko.sdjupocket.data.session

import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleStore
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/** Capture before dispatch. A history job inherits the activation but checks its own cancellation. */
internal class AccountOperation(
    private val accounts: AccountLifetime,
    modules: ModuleStore?,
    module: Builtin,
) {
    val generation = accounts.generation
    private val admission = modules?.let {
        it.admission(module) ?: throw CancellationException(module.title + "已停用")
    }

    fun check(context: CoroutineContext) {
        context.ensureActive()
        accounts.check(generation)
        admission?.commit {}
    }

    /** Account first, module second. Recheck cancellation after waiting for both locks. Local writes only. */
    fun <T> commit(context: CoroutineContext, write: () -> T): T = accounts.commit(generation) {
        val publish = {
            context.ensureActive()
            write()
        }
        if (admission == null) publish() else admission.commit(publish)
    }
}

/** Bind one lazy job, never the shared account scope or the repository, to this activation. */
internal fun Job.startFor(modules: ModuleStore?, module: Builtin) {
    val subscription = modules?.watch(module) { cancel() }
    if (subscription != null) invokeOnCompletion { subscription.close() }
    start()
}

internal fun CoroutineScope.launchFor(
    modules: ModuleStore,
    module: Builtin,
    block: suspend CoroutineScope.() -> Unit,
): Job = launch(start = CoroutineStart.LAZY, block = block).also { it.startFor(modules, module) }
