package com.sh1roko.sdjupocket.data.runtime

import com.sh1roko.sdjupocket.data.session.AccountOperation
import android.content.Context
import com.sh1roko.sdjupocket.di.ServiceLocator
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleStore
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.runBlocking

/** Called only on the JobService worker thread. The native service does not own app credentials. */
internal object ElectricityRenewalRunner {
    fun run(context: Context, stopped: () -> Boolean) {
        val modules = ModuleStore.get(context)
        val retired = AtomicBoolean()
        modules.watch(Builtin.Electricity) { retired.set(true) }.use {
            renew(context) { stopped() || retired.get() || !modules.current.enabled(Builtin.Electricity) }
        }
    }

    private fun renew(context: Context, stopped: () -> Boolean) {
        if (stopped()) return
        val session = ServiceLocator.sessionStore
        val operation = AccountOperation(session.accounts, ServiceLocator.modules, Builtin.Electricity)
        val generation = operation.generation
        val account = session.loginName
        if (stopped() || !RenewalPolicy.eligible(
                session.isLoggedIn, ElectricityRuntimeBootstrap.activeApk(context) != null,
                ServiceLocator.elecTokenStore.authorizedAccount, account,
            )
        ) return
        runBlocking {
            ServiceLocator.electricityRenewal.renewToken(account, generation, operation, background = true, stopped = stopped)
        }
    }
}
